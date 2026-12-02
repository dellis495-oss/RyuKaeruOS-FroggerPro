# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: Apache-2.0
# Sourced by build/envsetup.sh.
# Neutral build identity: otherwise ro.build.user / ro.build.host and the "eng.<user>" part of
# every build fingerprint carry the local login and hostname into each image, where any app
# can read them. Set your own values before sourcing envsetup.sh to override.
export BUILD_USERNAME="${BUILD_USERNAME:-kaeru}"
export BUILD_HOSTNAME="${BUILD_HOSTNAME:-ryukaeruos}"
