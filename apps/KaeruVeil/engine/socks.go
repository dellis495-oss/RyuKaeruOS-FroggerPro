// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package main

import (
	"context"
	"crypto/subtle"
	"encoding/binary"
	"errors"
	"io"
	"net"
	"net/netip"
	"time"
)

// socksDialer connects through Tor's private SOCKS socket.
func socksDialer(network, addr string) func(context.Context, netip.AddrPort) (net.Conn, error) {
	return func(ctx context.Context, dst netip.AddrPort) (net.Conn, error) {
		var d net.Dialer
		c, err := d.DialContext(ctx, network, addr)
		if err != nil {
			return nil, err
		}
		stop := context.AfterFunc(ctx, func() { c.Close() })
		if err := socksConnect(c, dst); err != nil {
			stop()
			c.Close()
			return nil, err
		}
		if !stop() {
			return nil, ctx.Err()
		}
		return c, nil
	}
}

func socksConnect(c net.Conn, dst netip.AddrPort) error {
	if _, err := c.Write([]byte{5, 1, 0}); err != nil {
		return err
	}
	var head [4]byte
	if _, err := io.ReadFull(c, head[:2]); err != nil {
		return err
	}
	if head[0] != 5 || head[1] != 0 {
		return errors.New("proxy refused the greeting")
	}
	if _, err := c.Write(append([]byte{5, 1, 0}, socksAddr(dst)...)); err != nil {
		return err
	}
	if _, err := io.ReadFull(c, head[:]); err != nil {
		return err
	}
	if head[1] != 0 {
		return errors.New("proxy could not connect")
	}
	_, err := readSocksAddr(c, head[3])
	return err
}

func socksAddr(a netip.AddrPort) []byte {
	kind := byte(1)
	if a.Addr().Is6() {
		kind = 4
	}
	out := append([]byte{kind}, a.Addr().AsSlice()...)
	return binary.BigEndian.AppendUint16(out, a.Port())
}

func readSocksAddr(r io.Reader, kind byte) (netip.AddrPort, error) {
	size := 0
	switch kind {
	case 1:
		size = 4
	case 4:
		size = 16
	default:
		return netip.AddrPort{}, errors.New("only plain addresses are supported")
	}
	buf := make([]byte, size+2)
	if _, err := io.ReadFull(r, buf); err != nil {
		return netip.AddrPort{}, err
	}
	ip, _ := netip.AddrFromSlice(buf[:size])
	return netip.AddrPortFrom(ip.Unmap(), binary.BigEndian.Uint16(buf[size:])), nil
}

// SocksServer is the door Tor uses to go out through the VPN in Both mode. It
// listens on this phone only and needs a password made up fresh each time, so no
// other app can use it.
type SocksServer struct {
	ln         net.Listener
	user, pass string
	dial       func(context.Context, netip.AddrPort) (net.Conn, error)
	ctx        context.Context
	cancel     context.CancelFunc
}

func NewSocksServer(user, pass string, dial func(context.Context, netip.AddrPort) (net.Conn, error)) (*SocksServer, error) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return nil, err
	}
	ctx, cancel := context.WithCancel(context.Background())
	s := &SocksServer{ln: ln, user: user, pass: pass, dial: dial, ctx: ctx, cancel: cancel}
	go func() {
		for {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			go s.serve(c)
		}
	}()
	return s, nil
}

func (s *SocksServer) Addr() string { return s.ln.Addr().String() }
func (s *SocksServer) Close()       { s.cancel(); s.ln.Close() }

func (s *SocksServer) serve(c net.Conn) {
	defer c.Close()
	stop := context.AfterFunc(s.ctx, func() { c.Close() })
	defer stop()
	_ = c.SetDeadline(time.Now().Add(20 * time.Second))
	dst, err := s.handshake(c)
	if err != nil {
		return
	}
	_ = c.SetDeadline(time.Time{})
	ctx, cancel := context.WithTimeout(s.ctx, 30*time.Second)
	out, err := s.dial(ctx, dst)
	cancel()
	reply := []byte{5, 0, 0, 1, 0, 0, 0, 0, 0, 0}
	if err != nil {
		reply[1] = 5
		_, _ = c.Write(reply)
		return
	}
	defer out.Close()
	stopOut := context.AfterFunc(s.ctx, func() { out.Close() })
	defer stopOut()
	if _, err := c.Write(reply); err != nil {
		return
	}
	relay(c, out)
}

func (s *SocksServer) handshake(c net.Conn) (netip.AddrPort, error) {
	none := netip.AddrPort{}
	bad := errors.New("bad request")
	readN := func(n int) ([]byte, error) {
		b := make([]byte, n)
		_, err := io.ReadFull(c, b)
		return b, err
	}
	h, err := readN(2)
	if err != nil || h[0] != 5 {
		return none, bad
	}
	methods, err := readN(int(h[1]))
	if err != nil {
		return none, err
	}
	offered := false
	for _, m := range methods {
		offered = offered || m == 2
	}
	if !offered {
		_, _ = c.Write([]byte{5, 0xff})
		return none, bad
	}
	if _, err := c.Write([]byte{5, 2}); err != nil {
		return none, err
	}
	if h, err = readN(2); err != nil || h[0] != 1 {
		return none, bad
	}
	user, err := readN(int(h[1]))
	if err != nil {
		return none, err
	}
	if h, err = readN(1); err != nil {
		return none, err
	}
	pass, err := readN(int(h[0]))
	if err != nil {
		return none, err
	}
	ok := subtle.ConstantTimeCompare(user, []byte(s.user)) & subtle.ConstantTimeCompare(pass, []byte(s.pass))
	if ok != 1 {
		_, _ = c.Write([]byte{1, 1})
		return none, bad
	}
	if _, err := c.Write([]byte{1, 0}); err != nil {
		return none, err
	}
	if h, err = readN(4); err != nil || h[0] != 5 || h[1] != 1 {
		return none, bad
	}
	return readSocksAddr(c, h[3])
}
