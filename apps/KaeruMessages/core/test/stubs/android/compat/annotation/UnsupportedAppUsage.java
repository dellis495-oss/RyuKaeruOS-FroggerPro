// SPDX-License-Identifier: GPL-3.0-only
// Only what Android's MMS classes need to run on a computer.
package android.compat.annotation;
public @interface UnsupportedAppUsage { int maxTargetSdk() default 0; long trackingBug() default 0; String publicAlternatives() default ""; }
