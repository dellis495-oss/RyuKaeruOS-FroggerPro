// SPDX-License-Identifier: GPL-3.0-only
// Only what Android's MMS classes need to run on a computer.
package android.content;
public class Context { public ContentResolver getContentResolver() { return new ContentResolver(); } }
