// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package main

import (
	"io"
	"sync/atomic"
)

// PacketIO is the phone's tunnel: one whole IP packet per call.
type PacketIO interface {
	io.Reader
	io.Writer
}

// Backend takes the packets apps send. It must not keep the slice after returning.
type Backend interface {
	Inbound(pkt []byte)
}

type backendBox struct{ b Backend }

// Hub owns the tunnel for as long as Veil is on. While modes change there is no
// backend, and packets are thrown away: traffic waits, it never goes around Veil.
type Hub struct {
	tun     PacketIO
	current atomic.Pointer[backendBox]
	Rx, Tx  atomic.Uint64
}

func NewHub(tun PacketIO) *Hub { return &Hub{tun: tun} }

func (h *Hub) Set(b Backend) {
	if b == nil {
		h.current.Store(nil)
		return
	}
	h.current.Store(&backendBox{b})
}

// Run reads until the tunnel closes.
func (h *Hub) Run() error {
	buf := make([]byte, 65535)
	for {
		n, err := h.tun.Read(buf)
		if err != nil {
			return err
		}
		if n == 0 {
			continue
		}
		if box := h.current.Load(); box != nil {
			h.Tx.Add(uint64(n))
			box.b.Inbound(buf[:n])
		}
	}
}

// Deliver hands an answer packet back to the apps, but only from the backend in
// charge, so a late packet of the previous mode is dropped.
func (h *Hub) Deliver(from Backend, pkt []byte) {
	if box := h.current.Load(); box == nil || box.b != from {
		return
	}
	h.Rx.Add(uint64(len(pkt)))
	_, _ = h.tun.Write(pkt)
}
