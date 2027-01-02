// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package main

import (
	"encoding/base64"
	"encoding/hex"
	"fmt"
	"net"
	"net/netip"
	"strconv"
	"strings"
)

// WGConfig is an ordinary WireGuard .conf file, checked line by line.
type WGConfig struct {
	private   string
	Addresses []netip.Prefix
	DNS       []netip.Addr
	MTU       int
	Peers     []WGPeer
}

type WGPeer struct {
	public, preshared string
	Allowed           []netip.Prefix
	Endpoint          string
	keepalive         int
}

func wgKey(v string) (string, error) {
	b, err := base64.StdEncoding.DecodeString(v)
	if err != nil || len(b) != 32 {
		return "", fmt.Errorf("a key is not valid")
	}
	return hex.EncodeToString(b), nil
}

func prefixes(v string) (out []netip.Prefix, err error) {
	for _, s := range strings.Split(v, ",") {
		s = strings.TrimSpace(s)
		if s == "" {
			continue
		}
		p, e := netip.ParsePrefix(s)
		if e != nil {
			a, e2 := netip.ParseAddr(s)
			if e2 != nil {
				return nil, fmt.Errorf("%q is not an address", s)
			}
			p = netip.PrefixFrom(a, a.BitLen())
		}
		out = append(out, p)
	}
	return out, nil
}

func number(v string, lo, hi int) (int, error) {
	n, err := strconv.Atoi(v)
	if err != nil || n < lo || n > hi {
		return 0, fmt.Errorf("%q is not allowed here", v)
	}
	return n, nil
}

func ParseWG(text string) (*WGConfig, error) {
	c := &WGConfig{MTU: 1280}
	section := ""
	var peer *WGPeer
	for i, line := range strings.Split(strings.TrimPrefix(text, "\ufeff"), "\n") {
		if p := strings.IndexByte(line, '#'); p >= 0 {
			line = line[:p]
		}
		line = strings.TrimSpace(line)
		if line == "" {
			continue
		}
		if strings.HasPrefix(line, "[") {
			section = strings.ToLower(line)
			switch section {
			case "[interface]":
			case "[peer]":
				c.Peers = append(c.Peers, WGPeer{keepalive: 25})
				peer = &c.Peers[len(c.Peers)-1]
			default:
				return nil, fmt.Errorf("line %d: unknown section", i+1)
			}
			continue
		}
		k, v, ok := strings.Cut(line, "=")
		if !ok {
			return nil, fmt.Errorf("line %d: not understood", i+1)
		}
		k, v = strings.ToLower(strings.TrimSpace(k)), strings.TrimSpace(v)
		var err error
		switch section + k {
		case "[interface]privatekey":
			c.private, err = wgKey(v)
		case "[interface]address":
			var p []netip.Prefix
			p, err = prefixes(v)
			c.Addresses = append(c.Addresses, p...)
		case "[interface]dns":
			for _, s := range strings.Split(v, ",") {
				// Search domains may stand here too; only addresses matter.
				if a, e := netip.ParseAddr(strings.TrimSpace(s)); e == nil {
					c.DNS = append(c.DNS, a)
				}
			}
		case "[interface]mtu":
			c.MTU, err = number(v, 1280, 1500)
		case "[interface]listenport", "[interface]table", "[interface]saveconfig", "[interface]fwmark",
			"[interface]preup", "[interface]postup", "[interface]predown", "[interface]postdown":
			// Only for desktop computers. Commands are never run.
		case "[peer]publickey":
			peer.public, err = wgKey(v)
		case "[peer]presharedkey":
			peer.preshared, err = wgKey(v)
		case "[peer]allowedips":
			var p []netip.Prefix
			p, err = prefixes(v)
			peer.Allowed = append(peer.Allowed, p...)
		case "[peer]endpoint":
			host, port, cut := cutPort(v)
			if !cut || host == "" {
				err = fmt.Errorf("the server address needs a port")
			} else if _, err = number(port, 1, 65535); err == nil {
				peer.Endpoint = v
			}
		case "[peer]persistentkeepalive":
			if v == "off" {
				v = "0"
			}
			if peer.keepalive, err = number(v, 0, 65535); peer.keepalive == 0 {
				peer.keepalive = 25 // keeps home routers from closing the way back
			}
		default:
			err = fmt.Errorf("%q is not known", k)
		}
		if err != nil {
			return nil, fmt.Errorf("line %d: %w", i+1, err)
		}
	}
	switch {
	case c.private == "":
		return nil, fmt.Errorf("the private key is missing")
	case len(c.Addresses) == 0:
		return nil, fmt.Errorf("the address is missing")
	case len(c.Peers) == 0:
		return nil, fmt.Errorf("the server part is missing")
	}
	for _, p := range c.Peers {
		if p.public == "" || p.Endpoint == "" || len(p.Allowed) == 0 {
			return nil, fmt.Errorf("the server part is not complete")
		}
	}
	return c, nil
}

func cutPort(v string) (host, port string, ok bool) {
	h, p, err := net.SplitHostPort(v)
	if err != nil {
		return "", "", false
	}
	return h, p, true
}

// CarriesAll tells whether the server takes all internet traffic of this kind.
func (c *WGConfig) CarriesAll(v6 bool) bool {
	for _, p := range c.Peers {
		for _, a := range p.Allowed {
			if a.Bits() == 0 && a.Addr().Is6() == v6 {
				return true
			}
		}
	}
	return false
}

// UAPI writes the settings the way wireguard-go wants them. Names must have been
// looked up already: "resolved" maps an Endpoint line to "ip:port".
func (c *WGConfig) UAPI(resolved map[string]string) (string, error) {
	var b strings.Builder
	fmt.Fprintf(&b, "private_key=%s\nreplace_peers=true\n", c.private)
	for _, p := range c.Peers {
		ep := p.Endpoint
		if r, ok := resolved[ep]; ok {
			ep = r
		}
		if _, err := netip.ParseAddrPort(ep); err != nil {
			return "", fmt.Errorf("the server's address could not be looked up")
		}
		fmt.Fprintf(&b, "public_key=%s\n", p.public)
		if p.preshared != "" {
			fmt.Fprintf(&b, "preshared_key=%s\n", p.preshared)
		}
		fmt.Fprintf(&b, "endpoint=%s\npersistent_keepalive_interval=%d\nreplace_allowed_ips=true\n", ep, p.keepalive)
		for _, a := range p.Allowed {
			fmt.Fprintf(&b, "allowed_ip=%s\n", a.Masked())
		}
	}
	return b.String(), nil
}
