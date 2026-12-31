// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Veil's engine. The app starts it, hands it the phone's tunnel over a private
// socket, then sends one JSON command per line and reads one JSON event per line.
package main

import (
	"bufio"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"os"
	"path/filepath"
	"sync"
	"syscall"
	"time"
)

type Command struct {
	Cmd      string            `json:"cmd"` // mode, network, newid, stats
	Mode     string            `json:"mode"`
	WG       string            `json:"wg"`
	Resolved map[string]string `json:"resolved"`
}

type CheckResult struct {
	Error     string   `json:"error,omitempty"`
	Addresses []string `json:"addresses,omitempty"`
	DNS       []string `json:"dns,omitempty"`
	Endpoints []string `json:"endpoints,omitempty"`
	MTU       int      `json:"mtu,omitempty"`
	AllV4     bool     `json:"allV4"`
	AllV6     bool     `json:"allV6"`
}

func check(text string) (r CheckResult) {
	c, err := ParseWG(text)
	if err != nil {
		r.Error = err.Error()
		return
	}
	for _, a := range c.Addresses {
		r.Addresses = append(r.Addresses, a.String())
	}
	for _, d := range c.DNS {
		r.DNS = append(r.DNS, d.String())
	}
	for _, p := range c.Peers {
		r.Endpoints = append(r.Endpoints, p.Endpoint)
	}
	r.MTU, r.AllV4, r.AllV6 = c.MTU, c.CarriesAll(false), c.CarriesAll(true)
	return
}

// receiveTunnel waits for the app to hand over the tunnel. The socket sits in the
// app's own folder, and only a caller with our own user id is accepted.
func receiveTunnel(path string, ready func()) (*os.File, error) {
	if err := os.Chmod(filepath.Dir(path), 0o700); err != nil {
		return nil, err
	}
	_ = os.Remove(path)
	l, err := net.ListenUnix("unix", &net.UnixAddr{Name: path, Net: "unix"})
	if err != nil {
		return nil, err
	}
	defer l.Close()
	defer os.Remove(path)
	if err := os.Chmod(path, 0o600); err != nil {
		return nil, err
	}
	_ = l.SetDeadline(time.Now().Add(20 * time.Second))
	ready()
	c, err := l.AcceptUnix()
	if err != nil {
		return nil, err
	}
	defer c.Close()
	raw, err := c.SyscallConn()
	if err != nil {
		return nil, err
	}
	var cred *syscall.Ucred
	var credErr error
	if err := raw.Control(func(fd uintptr) {
		cred, credErr = syscall.GetsockoptUcred(int(fd), syscall.SOL_SOCKET, syscall.SO_PEERCRED)
	}); err != nil {
		return nil, err
	}
	if credErr != nil || int(cred.Uid) != os.Getuid() {
		return nil, errors.New("wrong caller")
	}
	_ = c.SetDeadline(time.Now().Add(10 * time.Second))
	one, oob := make([]byte, 1), make([]byte, 64)
	_, n, _, _, err := c.ReadMsgUnix(one, oob)
	if err != nil {
		return nil, err
	}
	msgs, err := syscall.ParseSocketControlMessage(oob[:n])
	if err != nil || len(msgs) != 1 {
		return nil, errors.New("no tunnel received")
	}
	fds, err := syscall.ParseUnixRights(&msgs[0])
	if err != nil || len(fds) != 1 {
		return nil, errors.New("no tunnel received")
	}
	syscall.CloseOnExec(fds[0])
	if err := syscall.SetNonblock(fds[0], true); err != nil {
		return nil, err
	}
	return os.NewFile(uintptr(fds[0]), "tun"), nil
}

func main() {
	out := json.NewEncoder(os.Stdout)
	var outMu sync.Mutex
	emit := func(e Event) { outMu.Lock(); defer outMu.Unlock(); _ = out.Encode(e) }

	if len(os.Args) == 2 && os.Args[1] == "check" {
		text, _ := io.ReadAll(io.LimitReader(os.Stdin, 64<<10))
		_ = out.Encode(check(string(text)))
		return
	}
	if len(os.Args) != 4 || os.Args[1] != "run" {
		fmt.Fprintln(os.Stderr, "usage: veil check | veil run <private folder> <tor program>")
		os.Exit(2)
	}
	dir, torBin := os.Args[2], os.Args[3]
	file, err := receiveTunnel(filepath.Join(dir, "t"), func() { emit(Event{Event: "ready"}) })
	if err != nil {
		emit(Event{Event: "fatal", Message: err.Error()})
		os.Exit(1)
	}
	hub := NewHub(file)
	// The tunnel is opened with 1280, which fits every mode and every network.
	engine := NewEngine(hub, 1280, torBin, dir, emit)
	go func() {
		err := hub.Run()
		engine.Close()
		emit(Event{Event: "fatal", Message: "tunnel closed: " + err.Error()})
		os.Exit(1)
	}()

	lines := bufio.NewScanner(os.Stdin)
	lines.Buffer(make([]byte, 0, 4096), 256<<10)
	for lines.Scan() {
		var c Command
		if err := json.Unmarshal(lines.Bytes(), &c); err != nil {
			emit(Event{Event: "error", Message: "bad command"})
			continue
		}
		var err error
		switch c.Cmd {
		case "mode":
			err = engine.Switch(c.Mode, c.WG, c.Resolved)
		case "network":
			err = engine.NetworkChanged()
		case "newid":
			err = engine.NewIdentity()
		case "stats":
			emit(Event{Event: "stats", Rx: hub.Rx.Load(), Tx: hub.Tx.Load()})
		default:
			err = errors.New("unknown command")
		}
		if err != nil {
			emit(Event{Event: "error", Mode: c.Mode, Message: err.Error()})
		}
	}
	// The app is gone: take Tor down too.
	engine.Close()
}
