// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package com.nothing;

/**
 * Minimal stand-in for Nothing OS's feature-flag helper. Ryū KaeruOS ships none of the Nothing
 * OS features these ids gate (the stock implementation reads ro.build.nothing.feature.* bitsets),
 * so every query answers "not supported" and callers take their AOSP path.
 */
public final class NtFeaturesUtils {
    private NtFeaturesUtils() {}

    /** True only if every id is supported; with no Nothing OS features, always false. */
    public static boolean isSupport(int... featureIds) {
        return false;
    }
}
