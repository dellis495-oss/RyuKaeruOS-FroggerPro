// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package main

import (
	"bufio"
	"context"
	"crypto/ecdh"
	"crypto/rand"
	"encoding/base64"
	"fmt"
	"io"
	"net"
	"net/netip"
	"os"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"golang.zx2c4.com/wireguard/tun"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

// phone plays the apps' side: a small network stack whose packets enter the hub.
type phone struct{ d tun.Device }

func (p phone) Read(b []byte) (int, error) {
	s := []int{0}
	_, err := p.d.Read([][]byte{b}, s, 0)
	return s[0], err
}

var refused atomic.Int32 // "port unreachable" answers seen

func (p phone) Write(b []byte) (int, error) {
	v4 := b[0]>>4 == 4 && b[9] == 1 && b[20] == 3 && b[21] == 3
	v6 := b[0]>>4 == 6 && b[6] == 58 && b[40] == 1 && b[41] == 4
	if v4 || v6 {
		refused.Add(1)
	}
	return p.d.Write([][]byte{b}, 0)
}

func newPhone(t *testing.T, addrs ...string) (*Hub, *netstack.Net) {
	t.Helper()
	var local []netip.Addr
	for _, a := range addrs {
		local = append(local, netip.MustParseAddr(a))
	}
	d, n, err := netstack.CreateNetTUN(local,
		[]netip.Addr{netip.MustParseAddr("10.111.111.1")}, 1280)
	if err != nil {
		t.Fatal(err)
	}
	h := NewHub(phone{d})
	go h.Run()
	t.Cleanup(func() { d.Close() })
	return h, n
}

func try(n *netstack.Net, addr string, limit time.Duration) (string, error) {
	ctx, cancel := context.WithTimeout(context.Background(), limit)
	defer cancel()
	c, err := n.DialContextTCPAddrPort(ctx, netip.MustParseAddrPort(addr))
	if err != nil {
		return "", err
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(limit))
	fmt.Fprintf(c, "hello\n")
	return bufio.NewReader(c).ReadString('\n')
}

func echo(t *testing.T, l net.Listener) {
	t.Cleanup(func() { l.Close() })
	go func() {
		for {
			c, err := l.Accept()
			if err != nil {
				return
			}
			go func() { defer c.Close(); io.Copy(c, c) }()
		}
	}()
}

func TestTorStack(t *testing.T) {
	hub, apps := newPhone(t, "10.111.111.2", "fd11::2")
	target, _ := net.Listen("tcp", "127.0.0.1:0")
	echo(t, target)
	var asked atomic.Value
	dial := func(ctx context.Context, a netip.AddrPort) (net.Conn, error) {
		asked.Store(a.String())
		if a.Port() == 81 {
			return nil, io.EOF
		}
		return net.Dial("tcp", target.Addr().String())
	}
	dns, _ := net.ListenPacket("udp", "127.0.0.1:0")
	defer dns.Close()
	go func() {
		b := make([]byte, 1500)
		for {
			n, from, err := dns.ReadFrom(b)
			if err != nil {
				return
			}
			dns.WriteTo(append([]byte("answer:"), b[:n]...), from)
		}
	}()
	ts, err := NewTorStack(hub, 1280, dns.LocalAddr().String(), dial)
	if err != nil {
		t.Fatal(err)
	}
	// Without a backend nothing passes.
	if _, err := try(apps, "93.184.216.34:80", 700*time.Millisecond); err == nil {
		t.Fatal("traffic passed while no mode was on")
	}
	if asked.Load() != nil {
		t.Fatal("a connection was made while no mode was on")
	}
	hub.Set(ts)
	got, err := try(apps, "93.184.216.34:80", 5*time.Second)
	if err != nil || got != "hello\n" {
		t.Fatalf("got %q, %v", got, err)
	}
	if asked.Load() != "93.184.216.34:80" {
		t.Fatalf("asked for %v", asked.Load())
	}
	began := time.Now()
	if _, err := try(apps, "93.184.216.34:81", 5*time.Second); err == nil || time.Since(began) > 2*time.Second {
		t.Fatalf("a refused connection must fail at once: %v", err)
	}
	// Any name server address is answered by Tor.
	u, err := apps.DialUDPAddrPort(netip.AddrPort{}, netip.MustParseAddrPort("8.8.8.8:53"))
	if err != nil {
		t.Fatal(err)
	}
	u.Write([]byte("q"))
	u.SetReadDeadline(time.Now().Add(3 * time.Second))
	b := make([]byte, 100)
	n, err := u.Read(b)
	if err != nil || string(b[:n]) != "answer:q" {
		t.Fatalf("dns: %q %v", b[:n], err)
	}
	// Other UDP is refused at once, so apps try TCP instead of waiting. The answer
	// is looked for on the wire, because the test's own stack hides it from readers.
	refused.Store(0)
	for i, dst := range []string{"8.8.8.8:443", "[2001:4860:4860::8888]:443"} {
		q, err := apps.DialUDPAddrPort(netip.AddrPort{}, netip.MustParseAddrPort(dst))
		if err != nil {
			t.Fatal(err)
		}
		q.Write([]byte("quic"))
		for end := time.Now().Add(2 * time.Second); int(refused.Load()) <= i && time.Now().Before(end); {
			time.Sleep(10 * time.Millisecond)
		}
		if int(refused.Load()) != i+1 {
			t.Fatalf("%s was not refused", dst)
		}
	}
	ts.Close()
	if _, err := try(apps, "93.184.216.34:80", 700*time.Millisecond); err == nil {
		t.Fatal("traffic passed after closing")
	}
}

func TestSocks(t *testing.T) {
	target, _ := net.Listen("tcp", "127.0.0.1:0")
	echo(t, target)
	var asked atomic.Value
	s, err := NewSocksServer("u", "p", func(_ context.Context, a netip.AddrPort) (net.Conn, error) {
		asked.Store(a.String())
		return net.Dial("tcp", target.Addr().String())
	})
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	// Without the password.
	if _, err := socksDialer("tcp", s.Addr())(context.Background(), netip.MustParseAddrPort("1.2.3.4:5")); err == nil {
		t.Fatal("let in without a password")
	}
	login := func(pass string) (net.Conn, byte) {
		c, _ := net.Dial("tcp", s.Addr())
		c.SetDeadline(time.Now().Add(3 * time.Second))
		c.Write([]byte{5, 1, 2})
		io.ReadFull(c, make([]byte, 2))
		c.Write(append([]byte{1, 1, 'u', byte(len(pass))}, pass...))
		r := make([]byte, 2)
		io.ReadFull(c, r)
		return c, r[1]
	}
	if c, code := login("x"); code == 0 {
		c.Close()
		t.Fatal("wrong password accepted")
	}
	if asked.Load() != nil {
		t.Fatal("connected for a stranger")
	}
	c, code := login("p")
	defer c.Close()
	if code != 0 {
		t.Fatal("right password refused")
	}
	c.Write(append([]byte{5, 1, 0}, socksAddr(netip.MustParseAddrPort("[2001:db8::1]:443"))...))
	r := make([]byte, 10)
	if _, err := io.ReadFull(c, r); err != nil || r[1] != 0 {
		t.Fatalf("%v %v", r, err)
	}
	if asked.Load() != "[2001:db8::1]:443" {
		t.Fatal(asked.Load())
	}
}

func pair(t *testing.T) (private, public string) {
	k, err := ecdh.X25519().GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	e := base64.StdEncoding.EncodeToString
	return e(k.Bytes()), e(k.PublicKey().Bytes())
}

// server plays the Raspberry Pi: a real WireGuard peer with an echo service behind it.
func server(t *testing.T) (conf string) {
	t.Helper()
	sPriv, sPub := pair(t)
	cPriv, cPub := pair(t)
	port, _ := freeUDP()
	_, p, _ := cutPort(port)
	d, n, err := netstack.CreateNetTUN([]netip.Addr{netip.MustParseAddr("10.77.0.1")}, nil, 1280)
	if err != nil {
		t.Fatal(err)
	}
	cfg, err := ParseWG("[Interface]\nPrivateKey=" + sPriv + "\nAddress=10.77.0.1/24\n[Peer]\nPublicKey=" + cPub +
		"\nAllowedIPs=10.77.0.2/32\nEndpoint=127.0.0.1:9\n")
	if err != nil {
		t.Fatal(err)
	}
	dev, err := startWG(d, cfg, nil)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(dev.Close)
	if err := dev.IpcSet("listen_port=" + p + "\n"); err != nil {
		t.Fatal(err)
	}
	l, err := n.ListenTCPAddrPort(netip.MustParseAddrPort("10.77.0.1:80"))
	if err != nil {
		t.Fatal(err)
	}
	echo(t, l)
	return "[Interface]\nPrivateKey = " + cPriv + "\nAddress = 10.77.0.2/32\nDNS = 10.77.0.1, home.lan\n\n[Peer] # home\nPublicKey = " +
		sPub + "\nAllowedIPs = 0.0.0.0/0, ::/0\nEndpoint = home.example:" + p + "\n"
}

func waitFor(t *testing.T, ev chan Event, mode, stage string) {
	t.Helper()
	limit := time.After(15 * time.Second)
	for {
		select {
		case e := <-ev:
			if e.Event == "state" && e.Mode == mode && e.Stage == stage {
				return
			}
			if e.Stage == "retrying" {
				t.Log(e.Message)
			}
		case <-limit:
			t.Fatalf("never reached %s/%s", mode, stage)
		}
	}
}

// The fake Tor is this test program itself: it dials through the upstream it is
// given, so Both mode is tested with the real order: VPN first, then Tor.
func TestMain(m *testing.M) {
	if len(os.Args) > 1 && os.Args[1] == "--defaults-torrc" {
		fakeTor()
		return
	}
	os.Exit(m.Run())
}

func fakeTor() {
	rc := map[string]string{}
	sc := bufio.NewScanner(os.Stdin)
	for sc.Scan() {
		k, v, _ := strings.Cut(sc.Text(), " ")
		if k == "SocksPort" && !strings.Contains(v, "unix:") {
			continue
		}
		if strings.HasPrefix(v, "\"") {
			// Like the real Tor: nothing may follow a value that starts with a quote.
			if end := strings.IndexByte(v[1:], '"'); end != len(v)-2 {
				fmt.Println("[err] Excess data after quoted string:", sc.Text())
				return
			}
		}
		rc[k] = strings.Trim(v, "\"")
	}
	path, _, _ := strings.Cut(strings.TrimPrefix(rc["SocksPort"], "unix:\""), "\"")
	os.Remove(path)
	l, err := net.Listen("unix", path)
	if err != nil {
		fmt.Println("[err]", err)
		return
	}
	fmt.Println("[notice] Bootstrapped 45% (x)")
	fmt.Println("[notice] Bootstrapped 100% (done): Done")
	for {
		c, err := l.Accept()
		if err != nil {
			return
		}
		go func() {
			defer c.Close()
			io.ReadFull(c, make([]byte, 3))
			c.Write([]byte{5, 0})
			h := make([]byte, 4)
			io.ReadFull(c, h)
			dst, _ := readSocksAddr(c, h[3])
			up, err := net.Dial("tcp", rc["Socks5Proxy"])
			if err != nil {
				return
			}
			u, p := rc["Socks5ProxyUsername"], rc["Socks5ProxyPassword"]
			up.Write([]byte{5, 1, 2})
			io.ReadFull(up, make([]byte, 2))
			up.Write([]byte(string([]byte{1, byte(len(u))}) + u + string([]byte{byte(len(p))}) + p))
			io.ReadFull(up, make([]byte, 2))
			up.Write(append([]byte{5, 1, 0}, socksAddr(dst)...))
			relay(c, up)
		}()
	}
}

func TestModes(t *testing.T) {
	conf := server(t)
	hub, apps := newPhone(t, "10.77.0.2")
	ev := make(chan Event, 1000)
	self, _ := os.Executable()
	dir, _ := os.MkdirTemp("", "veil") // short path: sockets allow about 100 letters
	defer os.RemoveAll(dir)
	e := NewEngine(hub, 1280, self, dir, func(x Event) { ev <- x })
	defer e.Close()
	if err := e.Switch(modeVPN, conf, nil); err == nil {
		t.Fatal("started without knowing the server's address")
	}
	c, err := ParseWG(conf)
	if err != nil {
		t.Fatal(err)
	}
	_, port, _ := cutPort(c.Peers[0].Endpoint)
	known := map[string]string{c.Peers[0].Endpoint: "127.0.0.1:" + port}
	pass := func(mode string) {
		t.Helper()
		if err := e.Switch(mode, conf, known); err != nil {
			t.Fatal(err)
		}
		waitFor(t, ev, mode, "on")
		if got, err := try(apps, "10.77.0.1:80", 8*time.Second); err != nil || got != "hello\n" {
			t.Fatalf("%s: %q %v", mode, got, err)
		}
	}
	pass(modeVPN)
	pass(modeBoth)
	pass(modeVPN)
	if err := e.NetworkChanged(); err != nil {
		t.Fatal(err)
	}
	if got, err := try(apps, "10.77.0.1:80", 8*time.Second); err != nil || got != "hello\n" {
		t.Fatalf("after a network change: %q %v", got, err)
	}
	if err := e.Switch(modeOff, "", nil); err != nil {
		t.Fatal(err)
	}
	if _, err := try(apps, "10.77.0.1:80", 700*time.Millisecond); err == nil {
		t.Fatal("traffic passed after switching off")
	}
}

func TestTorDiesNothingLeaks(t *testing.T) {
	hub, apps := newPhone(t, "10.111.111.2")
	ev := make(chan Event, 100)
	e := NewEngine(hub, 1280, "/bin/false", filepath.Join(t.TempDir(), "x"), func(x Event) { ev <- x })
	defer e.Close()
	if err := e.Switch(modeTor, "", nil); err != nil {
		t.Fatal(err)
	}
	waitFor(t, ev, modeTor, "retrying")
	if _, err := try(apps, "1.1.1.1:80", 700*time.Millisecond); err == nil {
		t.Fatal("traffic passed without Tor")
	}
}

func TestConfig(t *testing.T) {
	priv, pub := pair(t)
	good := "[Interface]\nPrivateKey=" + priv + "\nAddress=10.0.0.2\nPostUp=rm -rf /\n[Peer]\nPublicKey=" + pub +
		"\nAllowedIPs=0.0.0.0/0\nEndpoint=[2001:db8::1]:51820\n"
	c, err := ParseWG(strings.ReplaceAll(good, "\n", "\r\n"))
	if err != nil {
		t.Fatal(err)
	}
	if !c.CarriesAll(false) || c.CarriesAll(true) || c.Addresses[0].String() != "10.0.0.2/32" {
		t.Fatalf("%+v", c)
	}
	u, err := c.UAPI(nil)
	if err != nil || !strings.Contains(u, "endpoint=[2001:db8::1]:51820\n") || strings.Contains(u, "rm") {
		t.Fatal(u, err)
	}
	for _, bad := range []string{"", "[Interface]\n", strings.Replace(good, priv, "abc", 1),
		strings.Replace(good, ":51820", "", 1), strings.Replace(good, ":51820", ":0", 1),
		strings.Replace(good, "[2001:db8::1]:51820", "2001:db8::1", 1),
		strings.Replace(good, "10.0.0.2", "ten", 1), "PrivateKey=" + priv, good + "Evil=1\n",
		strings.Replace(good, "AllowedIPs=0.0.0.0/0\n", "", 1)} {
		if _, err := ParseWG(bad); err == nil {
			t.Errorf("accepted: %q", bad)
		}
	}
}

func TestTorrcRefusesOddPaths(t *testing.T) {
	if _, err := (TorOptions{Dir: "/a\"\nLog debug", DNSAddr: "x"}).torrc(); err == nil {
		t.Fatal("accepted")
	}
	rc, err := (TorOptions{Dir: "/tmp/veil", DNSAddr: "127.0.0.1:5353", AppPort: true}).torrc()
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(rc, "IsolateDestAddr") || !strings.Contains(rc, "IsolateClientAddr") {
		t.Fatalf("missing stream isolation flags: %s", rc)
	}
}

func TestTorStackEmptyInbound(t *testing.T) {
	var ts TorStack
	ts.Inbound(nil)
	ts.Inbound([]byte{})
}

func TestWatchTor(t *testing.T) {
	dir, _ := os.MkdirTemp("", "veil")
	defer os.RemoveAll(dir)
	path := filepath.Join(dir, "c")
	l, err := net.Listen("unix", path)
	if err != nil {
		t.Fatal(err)
	}
	defer l.Close()
	var state atomic.Value
	state.Store("250-network-liveness=up")
	go func() {
		for {
			c, err := l.Accept()
			if err != nil {
				return
			}
			go func() {
				defer c.Close()
				r := bufio.NewReader(c)
				if line, _ := r.ReadString('\n'); line != "AUTHENTICATE\r\n" {
					return
				}
				fmt.Fprint(c, "250 OK\r\n")
				if line, _ := r.ReadString('\n'); line != "GETINFO network-liveness\r\n" {
					return
				}
				fmt.Fprintf(c, "%s\r\n250 OK\r\n", state.Load())
			}()
		}
	}()
	ctx, cancel := context.WithCancel(context.Background())
	got := make(chan bool, 10)
	done := make(chan struct{})
	go func() { watchTor(ctx, path, 10*time.Millisecond, func(on bool) { got <- on }); close(done) }()
	expect := func(want bool) {
		t.Helper()
		select {
		case on := <-got:
			if on != want {
				t.Fatalf("got %v, want %v", on, want)
			}
		case <-time.After(3 * time.Second):
			t.Fatalf("no news, want %v", want)
		}
	}
	state.Store("250-network-liveness=down")
	expect(false)
	state.Store("551 internal error") // no news, so no change
	time.Sleep(50 * time.Millisecond)
	state.Store("250-network-liveness=up")
	expect(true)
	cancel()
	<-done
	if len(got) != 0 {
		t.Fatal("more news than changes")
	}
}
