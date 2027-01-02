#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Builds prebuilt/obfs4 (the Tor Project's lyrebird) for the phone. lyrebird needs a newer Go than
# the source tree has; Go fetches exactly that version and checks it against Go's public checksum log.
# Usage: ROM_ROOT=<source tree> build-obfs4.sh. Module versions are pinned in lyrebird's go.sum.
set -euo pipefail
TAG=0.10.2 COMMIT=0b5d00a0abb2ba558b242713be19a96b377a64fd
here=$(cd "$(dirname "$(readlink -f "${BASH_SOURCE[0]}")")" && pwd); root=${ROM_ROOT:-$here/../../../../../..}
export PATH=$root/prebuilts/go/linux-x86/bin:$PATH GOTOOLCHAIN=go1.26.10 GOFLAGS=-modcacherw
export GOPATH=${GOPATH:-$HOME/Frogger/veil-engine/gopath}
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
git clone -q -c advice.detachedHead=false --depth 1 -b $TAG https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/lyrebird.git "$work/src"
[ "$(git -C "$work/src" rev-parse HEAD)" = $COMMIT ] || { echo "lyrebird $TAG is not the known commit" >&2; exit 1; }
cd "$work/src"
CGO_ENABLED=0 GOOS=android GOARCH=arm64 go build -trimpath -buildvcs=false -ldflags="-checklinkname=0 -s -w -buildid= -X main.lyrebirdVersion=$TAG" -o "$here/../prebuilt/obfs4" ./cmd/lyrebird
sha256sum "$here/../prebuilt/obfs4"
