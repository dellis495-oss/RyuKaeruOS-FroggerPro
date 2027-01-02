// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package main

import (
	"context"
	"net"
	"net/netip"
	"os"
	"strconv"
	"strings"
	"sync"

	"golang.zx2c4.com/wireguard/conn"
	"golang.zx2c4.com/wireguard/device"
	"golang.zx2c4.com/wireguard/tun"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

// WGTun lets WireGuard use the shared tunnel without owning it.
type WGTun struct {
	hub    *Hub
	mtu    int
	in     chan []byte
	events chan tun.Event
	done   chan struct{}
	once   sync.Once
	pool   sync.Pool
}

func NewWGTun(hub *Hub, mtu int) *WGTun {
	t := &WGTun{hub: hub, mtu: mtu, in: make(chan []byte, 1024),
		events: make(chan tun.Event, 1), done: make(chan struct{})}
	t.pool.New = func() any { return make([]byte, 0, 2048) }
	t.events <- tun.EventUp
	return t
}

func (t *WGTun) Inbound(pkt []byte) {
	b := append(t.pool.Get().([]byte)[:0], pkt...)
	select {
	case t.in <- b:
	default: // full, like any busy network card
		t.pool.Put(b)
	}
}

func (t *WGTun) Read(bufs [][]byte, sizes []int, offset int) (int, error) {
	put := func(i int, b []byte) {
		sizes[i] = copy(bufs[i][offset:], b)
		t.pool.Put(b)
	}
	select {
	case <-t.done:
		return 0, os.ErrClosed
	case b := <-t.in:
		put(0, b)
	}
	n := 1
	for n < len(bufs) {
		select {
		case b := <-t.in:
			put(n, b)
			n++
		default:
			return n, nil
		}
	}
	return n, nil
}

func (t *WGTun) Write(bufs [][]byte, offset int) (int, error) {
	for _, b := range bufs {
		t.hub.Deliver(t, b[offset:])
	}
	return len(bufs), nil
}

func (t *WGTun) File() *os.File           { return nil }
func (t *WGTun) MTU() (int, error)        { return t.mtu, nil }
func (t *WGTun) Name() (string, error)    { return "veil", nil }
func (t *WGTun) Events() <-chan tun.Event { return t.events }
func (t *WGTun) BatchSize() int           { return conn.IdealBatchSize }
func (t *WGTun) Close() error {
	t.once.Do(func() { close(t.done); close(t.events) })
	return nil
}

func startWG(d tun.Device, cfg *WGConfig, resolved map[string]string) (*device.Device, error) {
	uapi, err := cfg.UAPI(resolved)
	if err != nil {
		d.Close()
		return nil, err
	}
	dev := device.NewDevice(d, conn.NewDefaultBind(), device.NewLogger(device.LogLevelSilent, ""))
	if err := dev.IpcSet(uapi); err != nil {
		dev.Close()
		return nil, err
	}
	if err := dev.Up(); err != nil {
		dev.Close()
		return nil, err
	}
	return dev, nil
}

// lastHandshake is the time (seconds) the server last answered, 0 for never.
func lastHandshake(dev *device.Device) int64 {
	text, err := dev.IpcGet()
	if err != nil {
		return 0
	}
	var best int64
	for _, line := range strings.Split(text, "\n") {
		if v, ok := strings.CutPrefix(line, "last_handshake_time_sec="); ok {
			if n, _ := strconv.ParseInt(v, 10, 64); n > best {
				best = n
			}
		}
	}
	return best
}

// startInnerWG is the VPN used only by Tor in Both mode: no app packets enter it.
func startInnerWG(cfg *WGConfig, resolved map[string]string) (*device.Device,
	func(context.Context, netip.AddrPort) (net.Conn, error), error) {
	var local []netip.Addr
	for _, p := range cfg.Addresses {
		local = append(local, p.Addr())
	}
	d, n, err := netstack.CreateNetTUN(local, nil, cfg.MTU)
	if err != nil {
		return nil, nil, err
	}
	dev, err := startWG(d, cfg, resolved)
	if err != nil {
		return nil, nil, err
	}
	return dev, func(ctx context.Context, a netip.AddrPort) (net.Conn, error) {
		c, err := n.DialContextTCPAddrPort(ctx, a)
		if err != nil {
			return nil, err
		}
		return c, nil
	}, nil
}
