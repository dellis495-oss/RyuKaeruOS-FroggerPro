// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package main

import (
	"io"
	"net/http"
	"os"
	"strings"
	"testing"
	"time"
)

// TestRealTor runs only when VEIL_TOR names a Tor program: it goes to the real network.
func TestRealTor(t *testing.T) {
	bin := os.Getenv("VEIL_TOR")
	if bin == "" {
		t.Skip("VEIL_TOR is not set")
	}
	hub, apps := newPhone(t, "10.111.111.2")
	ev := make(chan Event, 1000)
	dir, err := os.MkdirTemp("", "veil")
	if err != nil {
		t.Fatal(err)
	}
	defer os.RemoveAll(dir)
	e := NewEngine(hub, 1280, bin, dir, func(x Event) { ev <- x })
	defer e.Close()
	began := time.Now()
	if err := e.Switch(modeTor, "", nil); err != nil {
		t.Fatal(err)
	}
	for on := false; !on; {
		select {
		case x := <-ev:
			on = x.Stage == "on"
			t.Log(time.Since(began).Round(time.Second), x.Stage, x.Progress, x.Message)
		case <-time.After(60 * time.Second):
			t.Fatal("Tor did not start")
		}
	}
	t.Log("ready after", time.Since(began).Round(time.Second))
	web := http.Client{Timeout: 40 * time.Second, Transport: &http.Transport{DialContext: apps.DialContext, DisableKeepAlives: true}}
	get := func(url string) string {
		r, err := web.Get(url)
		if err != nil {
			t.Fatal(err)
		}
		defer r.Body.Close()
		b, _ := io.ReadAll(io.LimitReader(r.Body, 1<<20))
		return string(b)
	}
	if !strings.Contains(get("https://check.torproject.org/api/ip"), `"IsTor":true`) {
		t.Fatal("not through Tor")
	}
	if err := e.NewIdentity(); err != nil {
		t.Fatal("new identity: ", err)
	}
	// The Tor Project's own onion address: names ending in .onion must work in any app.
	if !strings.Contains(strings.ToLower(get("http://2gzyxa5ihm7nsggfxnu52rck2vv4rvmdlkiu3zzui5du4xyclen53wid.onion/index.html")), "tor") {
		t.Fatal("onion page not right")
	}
}
