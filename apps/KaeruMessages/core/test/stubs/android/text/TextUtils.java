// SPDX-License-Identifier: GPL-3.0-only
// Only what Android's MMS classes need to run on a computer.
package android.text;
public class TextUtils { public static boolean isEmpty(CharSequence s) { return s == null || s.length() == 0; } }
