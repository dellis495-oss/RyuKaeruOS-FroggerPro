// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package main

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"fmt"
	"sync"
	"time"

	"golang.zx2c4.com/wireguard/device"
)

const (
	modeOff  = "off"
	modeVPN  = "vpn"
	modeTor  = "tor"
	modeBoth = "both"
)

// Event is one line of news for the app.
type Event struct {
	Event    string `json:"event"`
	Mode     string `json:"mode,omitempty"`
	Stage    string `json:"stage,omitempty"` // connecting, on, retrying, failed
	Progress int    `json:"progress,omitempty"`
	Message  string `json:"message,omitempty"`
	Rx       uint64 `json:"rx,omitempty"`
	Tx       uint64 `json:"tx,omitempty"`
}

type Engine struct {
	hub    *Hub
	mtu    int
	torBin string
	dir    string
	emit   func(Event)

	mu     sync.Mutex
	mode   string
	cancel context.CancelFunc
	done   chan struct{}
	devMu  sync.Mutex
	dev    *device.Device
}

func NewEngine(hub *Hub, mtu int, torBin, dir string, emit func(Event)) *Engine {
	return &Engine{hub: hub, mtu: mtu, torBin: torBin, dir: dir, emit: emit, mode: modeOff}
}

// Switch stops the old mode fully before the new one starts. In between, and
// whenever something fails, the hub has no backend: nothing gets out.
func (e *Engine) Switch(mode, wg string, resolved map[string]string) error {
	e.mu.Lock()
	defer e.mu.Unlock()
	var cfg *WGConfig
	switch mode {
	case modeOff, modeTor:
	case modeVPN, modeBoth:
		var err error
		if cfg, err = ParseWG(wg); err != nil {
			return err
		}
		if _, err = cfg.UAPI(resolved); err != nil {
			return err
		}
	default:
		return fmt.Errorf("unknown mode")
	}
	e.stop()
	e.mode = mode
	if mode == modeOff {
		e.emit(Event{Event: "state", Mode: mode, Stage: "off"})
		return nil
	}
	ctx, cancel := context.WithCancel(context.Background())
	e.cancel, e.done = cancel, make(chan struct{})
	go func(done chan struct{}) {
		defer close(done)
		defer e.hub.Set(nil)
		e.keepRunning(ctx, mode, cfg, resolved)
	}(e.done)
	return nil
}

func (e *Engine) stop() {
	if e.cancel != nil {
		e.cancel()
		<-e.done
		e.cancel = nil
	}
	e.hub.Set(nil)
}

func (e *Engine) Close() { e.mu.Lock(); defer e.mu.Unlock(); e.stop(); e.mode = modeOff }

func (e *Engine) keepRunning(ctx context.Context, mode string, cfg *WGConfig, resolved map[string]string) {
	wait := time.Second
	for ctx.Err() == nil {
		e.emit(Event{Event: "state", Mode: mode, Stage: "connecting"})
		began := time.Now()
		var err error
		if mode == modeVPN {
			err = e.runVPN(ctx, cfg, resolved)
		} else {
			err = e.runTorMode(ctx, mode, cfg, resolved)
		}
		e.hub.Set(nil)
		if ctx.Err() != nil {
			return
		}
		if time.Since(began) > time.Minute {
			wait = time.Second
		}
		e.emit(Event{Event: "state", Mode: mode, Stage: "retrying", Message: err.Error()})
		select {
		case <-ctx.Done():
		case <-time.After(wait):
		}
		wait = min(wait*2, 30*time.Second)
	}
}

func (e *Engine) setDev(d *device.Device) { e.devMu.Lock(); e.dev = d; e.devMu.Unlock() }

func (e *Engine) runVPN(ctx context.Context, cfg *WGConfig, resolved map[string]string) error {
	mtu := min(cfg.MTU, e.mtu)
	t := NewWGTun(e.hub, mtu)
	dev, err := startWG(t, cfg, resolved)
	if err != nil {
		return err
	}
	defer dev.Close()
	e.setDev(dev)
	defer e.setDev(nil)
	e.hub.Set(t)
	e.watch(ctx, dev, func(on bool) {
		stage := "connecting"
		if on {
			stage = "on"
		}
		e.emit(Event{Event: "state", Mode: modeVPN, Stage: stage})
	})
	return ctx.Err()
}

// watch reports when the server starts or stops answering. WireGuard shakes hands
// about every two minutes, so more than three without one means it is gone.
func (e *Engine) watch(ctx context.Context, dev *device.Device, change func(bool)) {
	tick := time.NewTicker(500 * time.Millisecond)
	defer tick.Stop()
	was := false
	for {
		select {
		case <-ctx.Done():
			return
		case <-tick.C:
		}
		last := lastHandshake(dev)
		on := last > 0 && time.Since(time.Unix(last, 0)) < 200*time.Second
		if on != was {
			was = on
			change(on)
			if on {
				tick.Reset(5 * time.Second)
			} else {
				tick.Reset(500 * time.Millisecond)
			}
		}
	}
}

func (e *Engine) runTorMode(ctx context.Context, mode string, cfg *WGConfig, resolved map[string]string) error {
	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	dns, err := freeUDP()
	if err != nil {
		return err
	}
	o := TorOptions{Binary: e.torBin, Dir: e.dir, DNSAddr: dns, AppPort: portFree(appPort)}
	if !o.AppPort {
		e.emit(Event{Event: "notice", Message: "Another app already uses Tor's usual port 9050."})
	}
	// After its start Tor can lose the server or the network; then nothing gets out and the owner must see it.
	report := func(on bool) {
		stage := "connecting"
		if on {
			stage = "on"
		}
		e.emit(Event{Event: "state", Mode: mode, Stage: stage})
	}
	var watching sync.WaitGroup
	whenUp := func() {
		watching.Go(func() { watchTor(ctx, o.controlPath(), 10*time.Second, report) })
	}
	if mode == modeBoth {
		dev, dial, err := startInnerWG(cfg, resolved)
		if err != nil {
			return err
		}
		defer dev.Close()
		whenUp = func() { watching.Go(func() { e.watch(ctx, dev, report) }) }
		e.setDev(dev)
		defer e.setDev(nil)
		up, err := NewSocksServer(randomWord(), randomWord(), dial)
		if err != nil {
			return err
		}
		defer up.Close()
		o.Upstream = up
	}
	ts, err := NewTorStack(e.hub, e.mtu, dns, socksDialer("unix", o.socksPath()))
	if err != nil {
		return err
	}
	defer ts.Close()
	defer e.hub.Set(nil)
	defer watching.Wait() // before the connections it looks at are closed
	defer cancel()
	var once sync.Once
	return runTor(ctx, o, func(n int) {
		if n < 100 {
			e.emit(Event{Event: "state", Mode: mode, Stage: "connecting", Progress: n})
			return
		}
		e.hub.Set(ts)
		e.emit(Event{Event: "state", Mode: mode, Stage: "on", Progress: 100})
		once.Do(whenUp)
	})
}

// NetworkChanged is called when the phone moves between Wi-Fi and mobile data.
func (e *Engine) NetworkChanged() error {
	e.devMu.Lock()
	defer e.devMu.Unlock()
	if e.dev == nil {
		return nil
	}
	return e.dev.BindUpdate()
}

func (e *Engine) NewIdentity() error {
	return newIdentity(TorOptions{Dir: e.dir}.controlPath())
}

func randomWord() string {
	b := make([]byte, 16)
	_, _ = rand.Read(b)
	return hex.EncodeToString(b)
}
