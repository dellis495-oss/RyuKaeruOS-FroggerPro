// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package main

import (
	"context"
	"io"
	"net"
	"net/netip"
	"sync"
	"time"

	"gvisor.dev/gvisor/pkg/buffer"
	"gvisor.dev/gvisor/pkg/tcpip"
	"gvisor.dev/gvisor/pkg/tcpip/adapters/gonet"
	"gvisor.dev/gvisor/pkg/tcpip/header"
	"gvisor.dev/gvisor/pkg/tcpip/link/channel"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv4"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv6"
	"gvisor.dev/gvisor/pkg/tcpip/stack"
	"gvisor.dev/gvisor/pkg/tcpip/transport/icmp"
	"gvisor.dev/gvisor/pkg/tcpip/transport/tcp"
	"gvisor.dev/gvisor/pkg/tcpip/transport/udp"
	"gvisor.dev/gvisor/pkg/waiter"
)

const nicID = 1

// TorStack turns the apps' packets back into connections and sends them to Tor.
// TCP goes to Tor's SOCKS port and name lookups to Tor's DNS port. Tor carries
// nothing else, so any other UDP is refused and apps fall back to TCP at once.
type TorStack struct {
	hub    *Hub
	stack  *stack.Stack
	link   *channel.Endpoint
	ctx    context.Context
	cancel context.CancelFunc
	dial   func(ctx context.Context, dst netip.AddrPort) (net.Conn, error)
	dns    string
	mu     sync.Mutex
	conns  map[net.Conn]struct{}
	closed bool
	dnsSem chan struct{}
}

func NewTorStack(hub *Hub, mtu int, dns string,
	dial func(context.Context, netip.AddrPort) (net.Conn, error)) (*TorStack, error) {
	s := stack.New(stack.Options{
		NetworkProtocols:   []stack.NetworkProtocolFactory{ipv4.NewProtocol, ipv6.NewProtocol},
		TransportProtocols: []stack.TransportProtocolFactory{tcp.NewProtocol, udp.NewProtocol, icmp.NewProtocol4, icmp.NewProtocol6},
	})
	sack := tcpip.TCPSACKEnabled(true)
	s.SetTransportProtocolOption(tcp.ProtocolNumber, &sack)
	ctx, cancel := context.WithCancel(context.Background())
	t := &TorStack{hub: hub, stack: s, link: channel.New(1024, uint32(mtu), ""),
		ctx: ctx, cancel: cancel, dial: dial, dns: dns, conns: map[net.Conn]struct{}{},
		dnsSem: make(chan struct{}, 128)}
	fail := func(e tcpip.Error) (*TorStack, error) {
		cancel()
		s.Close()
		return nil, &net.OpError{Op: "netstack", Err: errString(e.String())}
	}
	if e := s.CreateNIC(nicID, t.link); e != nil {
		return fail(e)
	}
	if e := s.SetPromiscuousMode(nicID, true); e != nil {
		return fail(e)
	}
	if e := s.SetSpoofing(nicID, true); e != nil {
		return fail(e)
	}
	s.SetRouteTable([]tcpip.Route{
		{Destination: header.IPv4EmptySubnet, NIC: nicID},
		{Destination: header.IPv6EmptySubnet, NIC: nicID},
	})
	tcpFwd := tcp.NewForwarder(s, 0, 1024, t.onTCP)
	s.SetTransportProtocolHandler(tcp.ProtocolNumber, tcpFwd.HandlePacket)
	udpFwd := udp.NewForwarder(s, t.onDNS)
	s.SetTransportProtocolHandler(udp.ProtocolNumber,
		func(id stack.TransportEndpointID, pkt *stack.PacketBuffer) bool {
			if id.LocalPort != 53 {
				return false // the stack answers "port unreachable"
			}
			return udpFwd.HandlePacket(id, pkt)
		})
	go t.pump()
	return t, nil
}

type errString string

func (e errString) Error() string { return string(e) }

func (t *TorStack) Inbound(pkt []byte) {
	if len(pkt) == 0 {
		return
	}
	var proto tcpip.NetworkProtocolNumber
	switch pkt[0] >> 4 {
	case 4:
		proto = ipv4.ProtocolNumber
	case 6:
		proto = ipv6.ProtocolNumber
	default:
		return
	}
	pb := stack.NewPacketBuffer(stack.PacketBufferOptions{Payload: buffer.MakeWithData(pkt)})
	t.link.InjectInbound(proto, pb)
	pb.DecRef()
}

func (t *TorStack) pump() {
	for {
		pkt := t.link.ReadContext(t.ctx)
		if pkt == nil {
			return
		}
		view := pkt.ToView()
		t.hub.Deliver(t, view.AsSlice())
		view.Release()
		pkt.DecRef()
	}
}

func addrPort(a tcpip.Address, port uint16) netip.AddrPort {
	ip, _ := netip.AddrFromSlice(a.AsSlice())
	return netip.AddrPortFrom(ip.Unmap(), port)
}

func (t *TorStack) onTCP(r *tcp.ForwarderRequest) {
	id := r.ID()
	ctx, cancel := context.WithTimeout(t.ctx, 2*time.Minute)
	defer cancel()
	// Connect first: the app only sees "connected" when the far side really is.
	out, err := t.dial(ctx, addrPort(id.LocalAddress, id.LocalPort))
	if err != nil {
		r.Complete(true)
		return
	}
	var wq waiter.Queue
	ep, e := r.CreateEndpoint(&wq)
	if e != nil {
		r.Complete(true)
		out.Close()
		return
	}
	r.Complete(false)
	in := gonet.NewTCPConn(&wq, ep)
	if !t.track(in, out) {
		return
	}
	defer t.untrack(in, out)
	relay(in, out)
}

func (t *TorStack) onDNS(r *udp.ForwarderRequest) {
	select {
	case t.dnsSem <- struct{}{}:
	default:
		return
	}
	var wq waiter.Queue
	ep, e := r.CreateEndpoint(&wq)
	if e != nil {
		<-t.dnsSem
		return
	}
	in := gonet.NewUDPConn(&wq, ep)
	go func() {
		defer func() { <-t.dnsSem }()
		out, err := net.Dial("udp", t.dns)
		if err != nil {
			in.Close()
			return
		}
		if !t.track(in, out) {
			return
		}
		defer t.untrack(in, out)
		go func() {
			defer in.Close()
			buf := make([]byte, 4096)
			for {
				_ = out.SetReadDeadline(time.Now().Add(30 * time.Second))
				n, err := out.Read(buf)
				if err != nil {
					return
				}
				if _, err := in.Write(buf[:n]); err != nil {
					return
				}
			}
		}()
		buf := make([]byte, 4096)
		for {
			_ = in.SetReadDeadline(time.Now().Add(30 * time.Second))
			n, err := in.Read(buf)
			if err != nil {
				return
			}
			if _, err := out.Write(buf[:n]); err != nil {
				return
			}
		}
	}()
}

// track remembers open connections so Close can end them. It closes them itself
// and answers false when the stack is already closing.
func (t *TorStack) track(cs ...net.Conn) bool {
	t.mu.Lock()
	defer t.mu.Unlock()
	for _, c := range cs {
		if t.closed {
			c.Close()
		} else {
			t.conns[c] = struct{}{}
		}
	}
	return !t.closed
}

func (t *TorStack) untrack(cs ...net.Conn) {
	t.mu.Lock()
	defer t.mu.Unlock()
	for _, c := range cs {
		c.Close()
		delete(t.conns, c)
	}
}

func (t *TorStack) Close() {
	t.mu.Lock()
	t.closed = true
	for c := range t.conns {
		c.Close()
	}
	t.mu.Unlock()
	t.cancel()
	t.link.Close()
	t.stack.Close()
}

// relay copies both ways and passes on a one-sided close.
func relay(a, b net.Conn) {
	var wg sync.WaitGroup
	one := func(dst, src net.Conn) {
		defer wg.Done()
		_, err := io.Copy(dst, src)
		if cw, ok := dst.(interface{ CloseWrite() error }); ok && err == nil {
			_ = cw.CloseWrite()
			return
		}
		a.Close()
		b.Close()
	}
	wg.Add(2)
	go one(a, b)
	go one(b, a)
	wg.Wait()
}
