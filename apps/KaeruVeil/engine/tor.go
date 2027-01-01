// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package main

import (
	"bufio"
	"context"
	"errors"
	"fmt"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"syscall"
	"time"
)

// appPort is where other apps on this phone, such as Kaeru Browser, find Tor.
const appPort = "127.0.0.1:9050"

type TorOptions struct {
	Binary, Dir, DNSAddr string
	AppPort              bool
	Upstream             *SocksServer // Both mode: Tor goes out through the VPN
}

func (o TorOptions) socksPath() string   { return filepath.Join(o.Dir, "s") }
func (o TorOptions) controlPath() string { return filepath.Join(o.Dir, "c") }

func (o TorOptions) torrc() (string, error) {
	for _, s := range []string{o.Dir, o.DNSAddr} {
		if strings.ContainsAny(s, "\"\\\r\n") {
			return "", errors.New("unusable path")
		}
	}
	var b strings.Builder
	fmt.Fprintf(&b, "DataDirectory \"%s\"\n", filepath.Join(o.Dir, "data"))
	fmt.Fprintf(&b, "SocksPort unix:\"%s\" IsolateDestAddr\n", o.socksPath())
	// Only the path is in quotes: Tor refuses options behind a fully quoted value.
	if o.AppPort {
		fmt.Fprintf(&b, "SocksPort %s IsolateClientAddr IsolateDestAddr\n", appPort)
	}
	fmt.Fprintf(&b, "ControlSocket \"%s\"\n", o.controlPath())
	fmt.Fprintf(&b, "DNSPort %s\n", o.DNSAddr)
	// Lets every app open .onion addresses: the name becomes a stand-in address.
	b.WriteString("AutomapHostsOnResolve 1\nAutomapHostsSuffixes .onion\n")
	b.WriteString("VirtualAddrNetworkIPv4 10.192.0.0/10\nVirtualAddrNetworkIPv6 [FC00::]/7\n")
	b.WriteString("ClientOnly 1\nAvoidDiskWrites 1\nSafeLogging 1\nLog notice stdout\n")
	fmt.Fprintf(&b, "__OwningControllerProcess %d\n", os.Getpid())
	if o.Upstream != nil {
		fmt.Fprintf(&b, "Socks5Proxy %s\nSocks5ProxyUsername %s\nSocks5ProxyPassword %s\n",
			o.Upstream.Addr(), o.Upstream.user, o.Upstream.pass)
	}
	return b.String(), nil
}

var bootLine = regexp.MustCompile(`Bootstrapped (\d+)%`)

// runTor runs Tor until it ends or ctx is cancelled, reporting its start progress.
func runTor(ctx context.Context, o TorOptions, progress func(int)) error {
	rc, err := o.torrc()
	if err != nil {
		return err
	}
	if err := os.MkdirAll(filepath.Join(o.Dir, "data"), 0o700); err != nil {
		return err
	}
	if err := os.Chmod(o.Dir, 0o700); err != nil {
		return err
	}
	none := filepath.Join(o.Dir, "none")
	if err := os.WriteFile(none, nil, 0o600); err != nil {
		return err
	}
	cmd := exec.CommandContext(ctx, o.Binary, "--defaults-torrc", none, "-f", "-")
	cmd.Stdin = strings.NewReader(rc)
	cmd.Env = []string{"HOME=" + o.Dir, "TMPDIR=" + o.Dir}
	cmd.Cancel = func() error { return cmd.Process.Signal(syscall.SIGTERM) }
	cmd.WaitDelay = 3 * time.Second
	out, err := cmd.StdoutPipe()
	if err != nil {
		return err
	}
	if err := cmd.Start(); err != nil {
		return err
	}
	last := ""
	lines := bufio.NewScanner(out)
	for lines.Scan() {
		if m := bootLine.FindStringSubmatch(lines.Text()); m != nil {
			n, _ := strconv.Atoi(m[1])
			progress(n)
		} else if strings.Contains(lines.Text(), "[err]") {
			last = lines.Text()
		}
	}
	err = cmd.Wait()
	if ctx.Err() != nil {
		return ctx.Err()
	}
	if last != "" {
		return errors.New(last)
	}
	if err == nil {
		err = errors.New("Tor stopped")
	}
	return err
}

// newIdentity makes Tor use fresh paths for everything opened from now on.
func newIdentity(control string) error {
	_, err := askTor(control, "SIGNAL NEWNYM")
	return err
}

// askTor sends one command to Tor's control socket and returns the first line of the answer.
func askTor(control, command string) (string, error) {
	c, err := net.DialTimeout("unix", control, 3*time.Second)
	if err != nil {
		return "", err
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(5 * time.Second))
	r := bufio.NewReader(c)
	answer := ""
	for _, line := range []string{"AUTHENTICATE", command} {
		if _, err := fmt.Fprintf(c, "%s\r\n", line); err != nil {
			return "", err
		}
		if answer, err = r.ReadString('\n'); err != nil {
			return "", err
		}
		if answer = strings.TrimSpace(answer); !strings.HasPrefix(answer, "250") {
			return "", errors.New(answer)
		}
	}
	return answer, nil
}

// watchTor reports when Tor itself notices that its connections get no answers any more, and when
// they do again. No answer from Tor says nothing about the network, so that changes nothing.
func watchTor(ctx context.Context, control string, every time.Duration, change func(bool)) {
	tick := time.NewTicker(every)
	defer tick.Stop()
	was := true
	for {
		select {
		case <-ctx.Done():
			return
		case <-tick.C:
		}
		answer, err := askTor(control, "GETINFO network-liveness")
		if err != nil || ctx.Err() != nil {
			continue
		}
		if up := strings.HasSuffix(answer, "=up"); up != was {
			was = up
			change(up)
		}
	}
}

func freeUDP() (string, error) {
	c, err := net.ListenPacket("udp", "127.0.0.1:0")
	if err != nil {
		return "", err
	}
	defer c.Close()
	return c.LocalAddr().String(), nil
}

func portFree(addr string) bool {
	l, err := net.Listen("tcp", addr)
	if err != nil {
		return false
	}
	l.Close()
	return true
}
