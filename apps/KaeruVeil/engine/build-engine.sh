#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Builds prebuilt/veil for the phone with the source tree's own Go. Module versions are pinned in go.sum.
set -euo pipefail
here=$(cd "$(dirname "$(readlink -f "${BASH_SOURCE[0]}")")" && pwd); root=$here/../../../../../..
export PATH=$root/prebuilts/go/linux-x86/bin:$PATH GOTOOLCHAIN=local GOFLAGS=-modcacherw
export GOPATH=${GOPATH:-$HOME/Frogger/veil-engine/gopath}
cd "$here"
CGO_ENABLED=0 go test ./...
CGO_ENABLED=0 GOOS=android GOARCH=arm64 go build -trimpath -ldflags='-s -w -buildid=' -o ../prebuilt/veil .
sha256sum ../prebuilt/veil
