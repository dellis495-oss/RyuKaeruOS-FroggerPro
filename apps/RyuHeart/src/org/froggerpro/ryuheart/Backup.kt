// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
//
// Backup to a USB drive: chroot images and the phone (user files, app data, settings).
//
// The work is done by root shell scripts that run in a terminal tab, so the user sees progress,
// can answer the y/N prompts and can Ctrl-C. This file only builds those scripts, finds the
// drive and lists existing backups. Nothing here touches the drive on its own.
//
// Layout on the drive (a "KaeruBackup" folder at its top):
//   chroots/<id>-<stamp>.img[.gz][.part.aaa ...]  + .sha256 + .info
//   phone-<stamp>/{files.tar[.gz], apps/<pkg>/{apks,data.tar,de.tar}, settings/, MANIFEST, *.sha256}
// Drives formatted FAT32 cap files at 4 GB, so archives are written as 4 GB parts there.
//
// Scripts are plain strings: `§` stands for `$` (so Kotlin never reads shell variables as
// string templates); [sh] swaps it back. Values that come from the drive (file names, the info
// and MANIFEST files) are never sourced or run, only read with sed, and names are checked with
// [safeName] before they reach a command line.
package org.froggerpro.ryuheart

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill

object UsbBackup {
    /** A mounted USB volume: [mount] is its raw mount point, e.g. /mnt/media_rw/1234-ABCD. */
    data class Volume(val mount: String, val fs: String, val totalKb: Long, val freeKb: Long) {
        val encrypted get() = mount == ENC_MOUNT
        val label get() = if (encrypted) "\uD83D\uDD12 KAERU-BACKUP" else mount.substringAfterLast('/')
        val isFat get() = fs.lowercase() in setOf("vfat", "msdos", "fat", "fat32")
    }

    /** The encrypted backup drive, once unlocked: LUKS2 on the whole USB disk, ext4 inside. */
    const val ENC_MOUNT = "/mnt/kaeru-backup"
    private const val ENC_MAPPER = "kaeru_backup"
    private const val ENC_LABEL = "KAERU-BACKUP"

    /** A USB disk (never the phone's own storage). [luksDev] is the node holding LUKS, or "". */
    data class Disk(val name: String, val model: String, val bytes: Long, val luksDev: String, val inUse: Boolean) {
        val isLuks get() = luksDev.isNotEmpty()
    }

    data class ChrootBackup(val name: String, val chroot: String, val bytes: Long, val stamp: String)
    data class PhoneBackup(val dir: String, val components: List<String>, val stamp: String)
    data class Found(val chroots: List<ChrootBackup>, val phones: List<PhoneBackup>)

    /** Components of a phone backup. */
    const val FILES = "files"
    const val APPS = "apps"
    const val SETTINGS = "settings"

    private fun sh(s: String) = s.replace('§', '$')

    /** Names that came from the drive may only be plain file names. */
    fun safeName(s: String) = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,119}$").matches(s) && !s.contains("..")

    /** Volumes only count when they are mounted under /mnt/media_rw (vold's raw mounts of USB/SD). */
    private fun safeMount(s: String) =
        s == ENC_MOUNT || (Regex("^/mnt/media_rw/[A-Za-z0-9._-]+$").matches(s) && !s.contains(".."))

    private fun safeDisk(s: String) = Regex("^sd[a-z]{1,2}$").matches(s)

    // ------------------------------------------------------------------ finding the drive

    private val DETECT = sh(
        """
        awk '(§2 ~ "^/mnt/media_rw/[^/]+§" && §2 != "/mnt/media_rw/emulated") || §2 == "/mnt/kaeru-backup" { print §2, §3 }' /proc/mounts | while read m t; do
            set -- §(df -k "§m" 2>/dev/null | tail -n 1)
            echo "§m|§t|§2|§4"
        done
        """.trimIndent()
    )

    suspend fun detect(): List<Volume> {
        val r = Root.run(DETECT, 20)
        if (!r.ok) return emptyList()
        return r.out.lines().mapNotNull { l ->
            val p = l.trim().split('|')
            if (p.size < 4 || !safeMount(p[0])) null
            else Volume(p[0], p[1], p[2].toLongOrNull() ?: 0, p[3].toLongOrNull() ?: 0)
        }
    }

    /** Lists the backups on [v] by reading only their small .info / MANIFEST files. */
    suspend fun scan(v: Volume): Found {
        if (!safeMount(v.mount)) return Found(emptyList(), emptyList())
        val bk = Root.q(v.mount + "/KaeruBackup")
        val script = sh(
            """
            BK=$bk
            [ ! -L "§BK" ] || exit 1
            key() { sed -n "s/^§1=//p" "§2" | head -n 1; }
            for f in "§BK"/chroots/*.info; do
                [ ! -L "§BK/chroots" ] && [ ! -L "§f" ] && [ -f "§f" ] || continue
                echo "C|§(basename "§f" .info)|§(key CHROOT "§f")|§(key SRC_BYTES "§f")|§(key STAMP "§f")"
            done
            for m in "§BK"/phone-*/MANIFEST; do
                [ ! -L "§{m%/*}" ] && [ ! -L "§m" ] && [ -f "§m" ] || continue
                echo "P|§(basename "§(dirname "§m")")|§(key COMPONENTS "§m")|§(key STAMP "§m")"
            done
            """.trimIndent()
        )
        val r = Root.run(script, 60)
        val chroots = mutableListOf<ChrootBackup>()
        val phones = mutableListOf<PhoneBackup>()
        for (l in r.out.lines()) {
            val p = l.trim().split('|')
            when {
                p.size >= 5 && p[0] == "C" && safeName(p[1]) && p[2] in Chroot.values().map { it.id } ->
                    chroots += ChrootBackup(p[1], p[2], p[3].toLongOrNull() ?: 0, p[4].take(20))
                p.size >= 4 && p[0] == "P" && safeName(p[1]) ->
                    phones += PhoneBackup(p[1], p[2].split(',').filter { it in setOf(FILES, APPS, SETTINGS) }, p[3].take(20))
            }
        }
        // Stamps are yyyymmdd-HHMMSS, so a text sort is a date sort.
        return Found(chroots.sortedByDescending { it.stamp }, phones.sortedByDescending { it.stamp })
    }

    // ------------------------------------------------------------------ the encrypted drive

    /** Shell shared by the encrypted-drive scripts: cs, mapper lookup, USB-disk guard, in-use check. */
    private fun encPrelude(disk: String) = sh(
        """
        NAME=${Root.q(disk)}; MAPPER=$ENC_MAPPER; MNT=$ENC_MOUNT
        die() { echo "[drive] ERROR: §*" >&2; exit 1; }
        cs() { cryptsetup --disable-locks "§@"; }
        case "§NAME" in sd[a-z]|sd[a-z][a-z]) ;; *) die "bad disk name" ;; esac
        # Only a disk that sits on the USB bus. The phone's own storage (sda-sdf) never passes.
        case "§(readlink -f "/sys/block/§NAME")" in */usb*) ;; *) die "§NAME is not a USB disk; refusing" ;; esac
        [ -b "/dev/block/§NAME" ] || die "no /dev/block/§NAME"
        mdev() { for p in /dev/mapper /dev/block/mapper; do [ -e "§p/§MAPPER" ] && { echo "§p/§MAPPER"; return; }; done; }
        # in_use: Android has the disk (or one of its partitions) mounted as a normal volume.
        in_use() {
            for dv in "/sys/block/§NAME/dev" "/sys/block/§NAME"/"§NAME"*/dev; do
                [ -f "§dv" ] || continue
                mm=§(tr ':' ',' < "§dv")
                grep -q "public:§mm " /proc/mounts && return 0
            done
            return 1
        }
        luks_node() {
            for dev in "/dev/block/§NAME" "/dev/block/§{NAME}1"; do
                [ -b "§dev" ] && cs isLuks "§dev" 2>/dev/null && { echo "§dev"; return; }
            done
        }
        """.trimIndent()
    )

    private fun ejectHint(volume: Volume) =
        if (volume.encrypted) "Lock the drive (Lock on the card) before unplugging it."
        else "Eject the drive in Android's storage settings before unplugging."

    /** Lock step appended to a script that ran on the encrypted drive: unmount and close it. */
    private fun lockSnippet() = sh(
        """
        echo; echo "[drive] locking the encrypted drive..."
        sync
        if umount $ENC_MOUNT 2>/dev/null; then
            cryptsetup --disable-locks close $ENC_MAPPER && { rmdir $ENC_MOUNT 2>/dev/null; echo "[drive] locked. Safe to unplug."; } \
                || echo "[drive] unmounted but could not close the mapper; use Lock on the card"
        else
            echo "[drive] could not unmount $ENC_MOUNT (still busy); use Lock on the card"
        fi
        """.trimIndent()
    )

    /** USB disks on this phone (never internal storage), with whether each holds LUKS or is mounted. */
    suspend fun detectDisks(): List<Disk> {
        val script = sh(
            """
            for d in /sys/block/sd*; do
                [ -d "§d" ] || continue
                n=§{d##*/}
                case "§(readlink -f "§d")" in */usb*) ;; *) continue ;; esac
                sec=§(cat "§d/size" 2>/dev/null); [ -n "§sec" ] || continue
                mdl=§(cat "§d/device/vendor" "§d/device/model" 2>/dev/null | tr '\n' ' ' | tr -c 'A-Za-z0-9 ._-' '_')
                luks=
                for dev in "/dev/block/§n" "/dev/block/§{n}1"; do
                    [ -b "§dev" ] && cryptsetup --disable-locks isLuks "§dev" 2>/dev/null && { luks=§{dev##*/}; break; }
                done
                use=0
                for dv in "§d/dev" "§d"/"§n"*/dev; do
                    [ -f "§dv" ] || continue
                    mm=§(tr ':' ',' < "§dv")
                    grep -q "public:§mm " /proc/mounts && use=1
                done
                [ -n "§luks" ] && grep -q " $ENC_MOUNT " /proc/mounts && use=1
                echo "D|§n|§mdl|§sec|§luks|§use"
            done
            """.trimIndent()
        )
        val r = Root.run(script, 30)
        if (!r.ok) return emptyList()
        return r.out.lines().mapNotNull { l ->
            val p = l.trim().split('|')
            if (p.size < 6 || p[0] != "D" || !safeDisk(p[1])) null
            else Disk(
                name = p[1],
                model = p[2].trim().replace(Regex("\\s+"), " ").ifBlank { "USB disk" },
                bytes = (p[3].toLongOrNull() ?: 0L) * 512L,
                luksDev = p[4].takeIf { it.isEmpty() || safeDisk(it.removeSuffix("1")) }.orEmpty(),
                inUse = p[5] == "1",
            )
        }
    }

    /** One-time setup: erase [disk] and make it a LUKS2 container holding an ext4 backup filesystem. */
    fun encryptedSetupScript(disk: Disk): String {
        require(safeDisk(disk.name)) { "unsafe disk name" }
        return encPrelude(disk.name) + "\n" + sh(
            """
            in_use && die "§NAME is mounted by Android. Eject it in Android's storage settings first."
            [ -n "§(mdev)" ] && die "an encrypted drive is already unlocked; lock it first"
            MDL=${Root.q(disk.model)}
            SEC=§(cat "/sys/block/§NAME/size")
            echo "[drive] §MDL, §(awk -v s="§SEC" 'BEGIN { printf "%.1f GB", s * 512 / 1e9 }')  (/dev/block/§NAME)"
            echo "[drive] EVERYTHING ON THIS DRIVE WILL BE ERASED and replaced by an encrypted backup volume."
            printf '[drive] Type the disk name (%s) to continue: ' "§NAME"; read t
            [ "§t" = "§NAME" ] || { echo cancelled; exit 1; }
            echo "[drive] Choose a passphrase. If you lose it the backups cannot be recovered."
            cs luksFormat --batch-mode --verify-passphrase --type luks2 --cipher aes-xts-plain64 --key-size 512 --hash sha256 \
                --pbkdf argon2id --pbkdf-memory 262144 --pbkdf-parallel 4 "/dev/block/§NAME" \
                || { echo "[drive] argon2id failed, trying PBKDF2"; cs luksFormat --batch-mode --verify-passphrase --type luks2 --cipher aes-xts-plain64 --key-size 512 --hash sha256 --pbkdf pbkdf2 "/dev/block/§NAME" || die "luksFormat failed"; }
            echo "[drive] Enter the same passphrase again to open it."
            cs open "/dev/block/§NAME" §MAPPER || die "could not open the new volume"
            M=§(mdev); [ -n "§M" ] || die "mapper device missing"
            mke2fs -q -t ext4 -I 256 -m 0 -L $ENC_LABEL "§M" || { cs close §MAPPER; die "mke2fs failed"; }
            mkdir -p §MNT && mount -t ext4 -o noatime,nosuid,nodev "§M" §MNT || { cs close §MAPPER; die "mount failed"; }
            mkdir -p §MNT/KaeruBackup; sync
            echo "[drive] DONE: encrypted backup drive is ready and unlocked at §MNT."
            echo "[drive] Plain dd/cryptsetup on a PC opens it: cryptsetup open /dev/sdX backup"
            """.trimIndent()
        )
    }

    fun encryptedUnlockScript(disk: Disk): String {
        require(safeDisk(disk.name)) { "unsafe disk name" }
        return encPrelude(disk.name) + "\n" + sh(
            """
            if grep -q " §MNT " /proc/mounts; then echo "[drive] already unlocked at §MNT"; exit 0; fi
            in_use && die "§NAME is mounted by Android. Eject it in Android's storage settings first."
            DEV=§(luks_node); [ -n "§DEV" ] || die "no encrypted volume found on §NAME"
            if [ -z "§(mdev)" ]; then
                echo "[drive] unlocking §DEV ..."
                cs open "§DEV" §MAPPER || die "wrong passphrase or open failed"
            fi
            M=§(mdev); [ -n "§M" ] || die "mapper device missing"
            mkdir -p §MNT && mount -t ext4 -o noatime,nosuid,nodev "§M" §MNT || { cs close §MAPPER; die "mount failed (not an ext4 backup volume?)"; }
            mkdir -p §MNT/KaeruBackup
            echo "[drive] unlocked at §MNT. Use Find USB drive, then back up."
            """.trimIndent()
        )
    }

    fun encryptedLockScript(): String = lockSnippet()

    // ------------------------------------------------------------------ shared script pieces

    /**
     * Checks the volume, then defines the helpers the scripts share: die, comp/decomp (gzip or
     * not), emit (write a stream, in 4 GB parts on FAT), readback/plain (read it again), a
     * progress ticker and hashes (sha256 file with relative names). [write] false skips the
     * writability test and mkdir, for restores.
     */
    private fun prelude(volume: Volume, compress: Boolean, write: Boolean): String {
        require(safeMount(volume.mount)) { "unsafe mount path" }
        val usb = Root.q(volume.mount)
        return sh(
            """
            USB=$usb
            COMPRESS=${if (compress) 1 else 0}
            die() { echo "[backup] ERROR: §*" >&2; exit 1; }
            case "§USB" in /mnt/media_rw/*|/mnt/kaeru-backup) ;; *) die "§USB is not a USB volume" ;; esac
            [ -d "§USB" ] || die "§USB is not mounted. Plug the drive in and let Android mount it first."
            FST=§(awk -v m="§USB" '§2 == m { t = §3 } END { print t }' /proc/mounts)
            [ -n "§FST" ] || die "§USB is not a mounted volume"
            case "§FST" in vfat|msdos|fat|fat32) FAT=1 ;; *) FAT=0 ;; esac
            BK="§USB/KaeruBackup"
            [ ! -L "§BK" ] || die "backup folder is a symbolic link"
            ${if (write) """
            probe=§(mktemp "§USB/.kaeru-w.XXXXXX") || die "§USB is read-only"
            rm -f "§probe" || die "cannot remove the writability check file"
            mkdir -p "§BK" || die "cannot create §BK"
            """.trimIndent() else ""}
            STAMP=§(date +%Y%m%d-%H%M%S)
            if [ "§COMPRESS" = 1 ] && ! command -v gzip >/dev/null 2>&1; then echo "[backup] gzip not found, storing uncompressed"; COMPRESS=0; fi
            EXT=; [ "§COMPRESS" = 1 ] && EXT=.gz
            comp() { if [ "§COMPRESS" = 1 ]; then gzip -1; else cat; fi; }
            decomp() { if [ "§COMPRESS" = 1 ]; then gzip -dc; else cat; fi; }
            emit() {
                if [ "§FAT" = 1 ]; then
                    command -v split >/dev/null 2>&1 || { echo "[backup] ERROR: FAT32 drive (4 GB file limit) and split is missing; format it exFAT or ext4" >&2; return 1; }
                    split -a 3 -b 4000000000 /dev/stdin "§1.part."
                else
                    cat > "§1"
                fi
            }
            readback() {
                if [ -e "§1" ] || [ -L "§1" ]; then set -- "§1"; else set -- "§1".part.*; fi
                for part do [ -f "§part" ] && [ ! -L "§part" ] || return 1; done
                cat "§@"
            }
            plain() (set -o pipefail; readback "§1" | decomp)
            ticker() {
                while sleep 10; do
                    kb=§(du -ck "§1"* 2>/dev/null | tail -n 1 | cut -f1)
                    echo "[backup] written so far: §(awk -v k="§kb" 'BEGIN { printf "%.0f", k / 1024 }') MiB"
                done
            }
            archive_hashes() (
                cd "§1" || exit 1
                found=0
                for f in "§2" "§2".part.*; do
                    [ -e "§f" ] || [ -L "§f" ] || continue
                    [ -f "§f" ] && [ ! -L "§f" ] || exit 1
                    sha256sum "§f" || exit 1
                    found=1
                done
                [ "§found" = 1 ]
            )
            hashes() { archive_hashes "§1" "§2" > "§1/§2.sha256"; }
            verify_hashes() (
                set -o pipefail
                manifest="§1/§2.sha256"
                [ -f "§manifest" ] && [ ! -L "§manifest" ] || exit 1
                archive_hashes "§1" "§2" | cmp -s - "§manifest"
            )
            # Recompute the entire relative file list, never follow paths supplied by a manifest.
            phone_hashes() (
                set -o pipefail
                cd "§1" || exit 1
                export LC_ALL=C
                find . ! -type d ! -path './INTEGRITY.sha256' -print0 | sort -z |
                while IFS= read -r -d '' item; do
                    [ -f "§item" ] && [ ! -L "§item" ] || exit 1
                    sha256sum "§item" || exit 1
                done
            )
            # verify_tar <file>: the archive reads back, decompresses and lists cleanly.
            verify_tar() (
                set -o pipefail
                readback "§1" | decomp | tar -tf - >/dev/null
            )
            """.trimIndent()
        )
    }

    /** A y/N question asked in the terminal; anything but y cancels the whole script. */
    private fun confirm(question: String) =
        "printf '%s [y/N] ' ${Root.q(question)}; read a; case \"\$a\" in y|Y) ;; *) echo cancelled; exit 1 ;; esac"

    // ------------------------------------------------------------------ chroot backup / restore

    /** Lock the encrypted drive again at the end of a script when asked (no-op on plain drives). */
    private fun lockTail(volume: Volume, lockAfter: Boolean) =
        if (lockAfter && volume.encrypted) "\n" + lockSnippet() else ""

    fun chrootBackupScript(volume: Volume, c: Chroot, toolsDir: String, compress: Boolean, lockAfter: Boolean = false) =
        chrootBackupCore(volume, c, toolsDir, compress) + lockTail(volume, lockAfter)

    /**
     * Back up multiple chroot images in a single verified batch: checks combined space up front,
     * prompts once if any selected chroot is mounted, backs up & verifies each chroot in order,
     * remounts any that were running, and locks the encrypted drive once at the end when asked.
     */
    fun chrootsBackupScript(
        volume: Volume,
        chroots: List<Chroot>,
        toolsDir: String,
        compress: Boolean,
        lockAfter: Boolean = false,
    ): String {
        val list = chroots.distinct()
        require(list.isNotEmpty()) { "select at least one chroot" }
        if (list.size == 1) return chrootBackupScript(volume, list.first(), toolsDir, compress, lockAfter)
        require(Regex("^[A-Za-z0-9._/-]+$").matches(toolsDir)) { "unsafe tools dir" }
        val ids = list.joinToString(" ") { it.id }
        val total = list.size
        return prelude(volume, compress, write = true) + "\n" + sh(
            """
            DIR=${Root.q(toolsDir)}
            D="§BK/chroots"
            [ ! -L "§D" ] && mkdir -p "§D" || die "cannot use §D"

            # Pre-flight: verify every selected image exists, check combined space, and find mounted chroots.
            TOTAL_NEED=0
            MOUNTED_LIST=""
            for ID in $ids; do
                BA_IMG=""; BA_MNT=""
                CHROOT="§ID"; . "§DIR/ba-common.sh" || die "failed loading config for §ID"
                [ -f "§BA_IMG" ] || die "no image at §BA_IMG (for §ID)"
                SRC=§(stat -c %s "§BA_IMG")
                IMGKB=§(du -k "§BA_IMG" | cut -f1)
                if [ "§COMPRESS" = 1 ]; then NEEDKB="§IMGKB"; else NEEDKB=§(awk -v s="§SRC" 'BEGIN { printf "%.0f", (s + 1023) / 1024 }'); fi
                TOTAL_NEED=§(awk -v a="§TOTAL_NEED" -v b="§NEEDKB" 'BEGIN { printf "%.0f", a + b }')
                echo "[backup] queued §ID: §SRC bytes (§IMGKB KiB on disk, need ~§NEEDKB KiB)"
                if awk -v m="§BA_MNT" '§2 == m { f = 1 } END { exit !f }' /proc/mounts; then
                    MOUNTED_LIST="§MOUNTED_LIST §ID"
                fi
            done
            FREEKB=§(df -k "§USB" | tail -n 1 | awk '{ print §4 }')
            echo "[backup] batch ($total chroots): need ~§TOTAL_NEED KiB total, drive §FST has §FREEKB KiB free"
            awk -v n="§TOTAL_NEED" -v f="§FREEKB" 'BEGIN { exit !(f > n) }' || die "not enough space on the drive for ~§TOTAL_NEED KiB"

            if [ -n "§MOUNTED_LIST" ]; then
                echo "[backup] mounted chroot(s):§MOUNTED_LIST"
                ${confirm("Mounted chroot(s) must be stopped for a consistent copy and programs running in them are killed. Continue?")}
            fi

            IDX=0
            for ID in $ids; do
                IDX=§((IDX + 1))
                BA_IMG=""; BA_MNT=""
                CHROOT="§ID"; . "§DIR/ba-common.sh"
                SRC=§(stat -c %s "§BA_IMG")
                NAME="§ID-§STAMP.img§EXT"; OUT="§D/§NAME"
                for existing in "§OUT" "§OUT".part.* "§OUT.sha256" "§OUT.info"; do
                    [ ! -e "§existing" ] && [ ! -L "§existing" ] || die "backup destination already exists: §existing"
                done
                WAS=0
                if awk -v m="§BA_MNT" '§2 == m { f = 1 } END { exit !f }' /proc/mounts; then
                    WAS=1
                    echo "[backup] [§IDX/$total] stopping §ID..."
                    CHROOT="§ID" sh "§DIR/ba-umount.sh" || die "could not stop §ID (use Unbind / force under Linux)"
                fi
                echo "[backup] [§IDX/$total] writing §OUT"
                ticker "§OUT" & TK=§!
                comp < "§BA_IMG" | emit "§OUT"
                kill §TK 2>/dev/null; wait §TK 2>/dev/null
                sync; echo 3 > /proc/sys/vm/drop_caches 2>/dev/null
                echo "[backup] [§IDX/$total] verifying §ID (reading everything back)..."
                GOT=§(set -o pipefail; plain "§OUT" | wc -c | tr -d ' ') || GOT=unreadable
                if [ "§GOT" != "§SRC" ]; then
                    echo "[backup] FAILED on §ID: read back §GOT bytes, expected §SRC. Removing incomplete backup." >&2
                    rm -f "§OUT" "§OUT".part.*
                    [ "§WAS" = 1 ] && CHROOT="§ID" sh "§DIR/ba-mount.sh"
                    exit 1
                fi
                if ! hashes "§D" "§NAME"; then
                    [ "§WAS" = 1 ] && CHROOT="§ID" sh "§DIR/ba-mount.sh"
                    die "could not write the backup checksum for §ID"
                fi
                {
                    echo "KIND=chroot"; echo "CHROOT=§ID"; echo "STAMP=§STAMP"; echo "FILE=§NAME"
                    echo "SRC_BYTES=§SRC"; echo "COMPRESSED=§COMPRESS"; echo "FS=§FST"
                    echo "DEVICE=§(getprop ro.product.device)"; echo "ROM=§(getprop ro.build.fingerprint)"
                } > "§D/§NAME.info"
                sync
                [ "§WAS" = 1 ] && { echo "[backup] [§IDX/$total] starting §ID again"; CHROOT="§ID" sh "§DIR/ba-mount.sh"; }
                echo "[backup] [§IDX/$total] DONE: §OUT (verified, sha256 in §NAME.sha256)"
            done
            echo "[backup] ALL DONE ($total chroots backed up and verified)."
            echo "[backup] ${ejectHint(volume)}"
            """.trimIndent(),
        ) + lockTail(volume, lockAfter)
    }

    private fun chrootBackupCore(volume: Volume, c: Chroot, toolsDir: String, compress: Boolean): String {
        require(Regex("^[A-Za-z0-9._/-]+$").matches(toolsDir)) { "unsafe tools dir" }
        return prelude(volume, compress, write = true) + "\n" + sh(
            """
            ID=${Root.q(c.id)}; DIR=${Root.q(toolsDir)}
            CHROOT="§ID"; . "§DIR/ba-common.sh"
            [ -f "§BA_IMG" ] || die "no image at §BA_IMG"
            SRC=§(stat -c %s "§BA_IMG")
            IMGKB=§(du -k "§BA_IMG" | cut -f1)
            FREEKB=§(df -k "§USB" | tail -n 1 | awk '{ print §4 }')
            # Uncompressed streams expand sparse holes to the full logical image size; compressed only needs ~allocated bytes.
            if [ "§COMPRESS" = 1 ]; then NEEDKB="§IMGKB"; else NEEDKB=§(awk -v s="§SRC" 'BEGIN { printf "%.0f", (s + 1023) / 1024 }'); fi
            echo "[backup] §ID: image §SRC bytes (§IMGKB KiB on disk), need ~§NEEDKB KiB, drive §FST with §FREEKB KiB free"
            awk -v n="§NEEDKB" -v f="§FREEKB" 'BEGIN { exit !(f > n) }' || die "not enough space on the drive for §NEEDKB KiB"
            D="§BK/chroots"
            [ ! -L "§D" ] && mkdir -p "§D" || die "cannot use §D"
            NAME="§ID-§STAMP.img§EXT"; OUT="§D/§NAME"
            for existing in "§OUT" "§OUT".part.* "§OUT.sha256" "§OUT.info"; do
                [ ! -e "§existing" ] && [ ! -L "§existing" ] || die "backup destination already exists"
            done
            WAS=0
            if awk -v m="§BA_MNT" '§2 == m { f = 1 } END { exit !f }' /proc/mounts; then
                WAS=1
                ${confirm("The chroot is mounted. It must be stopped for a consistent copy and programs running in it are killed. Continue?")}
                CHROOT="§ID" sh "§DIR/ba-umount.sh" || die "could not stop §ID (use Unbind / force under Linux)"
            fi
            echo "[backup] writing §OUT"
            ticker "§OUT" & TK=§!
            comp < "§BA_IMG" | emit "§OUT"
            kill §TK 2>/dev/null; wait §TK 2>/dev/null
            sync; echo 3 > /proc/sys/vm/drop_caches 2>/dev/null
            echo "[backup] verifying (reading everything back)..."
            GOT=§(set -o pipefail; plain "§OUT" | wc -c | tr -d ' ') || GOT=unreadable
            if [ "§GOT" != "§SRC" ]; then
                echo "[backup] FAILED: read back §GOT bytes, expected §SRC. Removing the incomplete backup." >&2
                rm -f "§OUT" "§OUT".part.*
                [ "§WAS" = 1 ] && CHROOT="§ID" sh "§DIR/ba-mount.sh"
                exit 1
            fi
            if ! hashes "§D" "§NAME"; then
                [ "§WAS" = 1 ] && CHROOT="§ID" sh "§DIR/ba-mount.sh"
                die "could not write the backup checksum"
            fi
            {
                echo "KIND=chroot"; echo "CHROOT=§ID"; echo "STAMP=§STAMP"; echo "FILE=§NAME"
                echo "SRC_BYTES=§SRC"; echo "COMPRESSED=§COMPRESS"; echo "FS=§FST"
                echo "DEVICE=§(getprop ro.product.device)"; echo "ROM=§(getprop ro.build.fingerprint)"
            } > "§D/§NAME.info"
            sync
            [ "§WAS" = 1 ] && { echo "[backup] starting §ID again"; CHROOT="§ID" sh "§DIR/ba-mount.sh"; }
            echo "[backup] DONE: §OUT (verified, sha256 in §NAME.sha256)"
            echo "[backup] ${ejectHint(volume)}"
            """.trimIndent()
        )
    }

    fun chrootRestoreScript(volume: Volume, b: ChrootBackup, toolsDir: String, lockAfter: Boolean = false) =
        chrootRestoreCore(volume, b, toolsDir) + lockTail(volume, lockAfter)

    private fun chrootRestoreCore(volume: Volume, b: ChrootBackup, toolsDir: String): String {
        require(safeName(b.name)) { "unsafe backup name" }
        require(Regex("^[A-Za-z0-9._/-]+$").matches(toolsDir)) { "unsafe tools dir" }
        val c = Chroot.values().first { it.id == b.chroot }
        return prelude(volume, compress = false, write = false) + "\n" + sh(
            """
            ID=${Root.q(c.id)}; DIR=${Root.q(toolsDir)}; NAME=${Root.q(b.name)}
            D="§BK/chroots"; F="§D/§NAME"
            [ ! -L "§D" ] && [ ! -L "§D/§NAME.info" ] || die "backup metadata is a symbolic link"
            info() { sed -n "s/^§1=//p" "§D/§NAME.info" | head -n 1; }
            [ -f "§D/§NAME.info" ] || die "no §NAME.info on the drive"
            [ "§(info CHROOT)" = "§ID" ] || die "this backup is of §(info CHROOT), not §ID"
            COMPRESS=§(info COMPRESSED); [ "§COMPRESS" = 1 ] || COMPRESS=0
            SRC=§(info SRC_BYTES)
            [ -n "§SRC" ] || die "info file has no size"
            [ -f "§F" ] || ls "§F".part.* >/dev/null 2>&1 || die "backup data files are missing"
            CHROOT="§ID"; . "§DIR/ba-common.sh"
            echo "[restore] checking sha256 of the backup..."
            verify_hashes "§D" "§NAME" || die "checksum mismatch: the backup is damaged"
            FREEKB=§(df -k "§(dirname "§BA_IMG")" | tail -n 1 | awk '{ print §4 }')
            awk -v n="§SRC" -v f="§FREEKB" 'BEGIN { exit !(f * 1024 > n * 1.02) }' || die "not enough free space on the phone for §SRC bytes (the old image stays untouched)"
            ${confirm("Restore this backup over the chroot? The current image is kept as <image>.pre-restore (an older .pre-restore is replaced).")}
            if awk -v m="§BA_MNT" '§2 == m { f = 1 } END { exit !f }' /proc/mounts; then
                CHROOT="§ID" sh "§DIR/ba-umount.sh" || die "could not stop §ID first"
            fi
            TMP="§BA_IMG.restoring"; rm -f "§TMP"
            echo "[restore] writing §TMP (this takes a while)..."
            plain "§F" > "§TMP" || { rm -f "§TMP"; die "restore failed (disk full or damaged backup); the old image is untouched"; }
            [ "§(stat -c %s "§TMP")" = "§SRC" ] || { rm -f "§TMP"; die "restored size does not match; the old image is untouched"; }
            if [ -f "§BA_IMG" ]; then rm -f "§BA_IMG.pre-restore"; mv "§BA_IMG" "§BA_IMG.pre-restore" || die "could not move the old image"; fi
            mv "§TMP" "§BA_IMG" || die "could not move the restored image into place"
            sync
            echo "[restore] DONE. Mount §ID in RyuHeart, under Linux > Environments."
            echo "[restore] The image is fully allocated (not sparse); run fstrim in the mounted chroot to reclaim space."
            echo "[restore] Delete §BA_IMG.pre-restore once you are happy with the result."
            """.trimIndent()
        )
    }

    // ------------------------------------------------------------------ phone backup / restore

    fun phoneBackupScript(volume: Volume, parts: Set<String>, compress: Boolean, lockAfter: Boolean = false) =
        phoneBackupCore(volume, parts, compress) + lockTail(volume, lockAfter)

    private fun phoneBackupCore(volume: Volume, parts: Set<String>, compress: Boolean): String {
        val files = FILES in parts; val apps = APPS in parts; val settings = SETTINGS in parts
        return prelude(volume, compress, write = true) + "\n" + sh(
            """
            P="§BK/phone-§STAMP"; mkdir "§P" || die "cannot create new backup folder §P"
            echo "[backup] phone backup -> §P (fs §FST, compress §COMPRESS)"
            ${if (volume.encrypted) """echo "[backup] drive is encrypted (LUKS2)"""" else """echo "[backup] WARNING: this copy is not encrypted. Keep the drive safe.""""}
            FREEKB=§(df -k "§USB" | tail -n 1 | awk '{ print §4 }')
            echo "[backup] drive has §FREEKB KiB free"
            echo "[backup] estimating the size..."
            EST=0
            ${if (files) "EST=§((EST + §(du -sk /data/media/0 2>/dev/null | cut -f1) + 0))" else ""}
            ${if (apps) "EST=§((EST + §(du -sk /data/data 2>/dev/null | cut -f1) + 0))" else ""}
            echo "[backup] about §EST KiB to copy (before compression)"
            if ! awk -v n="§EST" -v f="§FREEKB" 'BEGIN { exit !(f > n) }'; then
                echo "[backup] WARNING: that may not fit on the drive (compression only helps for some data)"
                ${confirm("Continue anyway?")}
            fi
            FAILED=
            ${if (files) """
            echo; echo "[files] /data/media/0 ..."
            OUT="§P/files.tar§EXT"
            ticker "§OUT" & TK=§!
            tar -cf - -C /data/media/0 --exclude='./Android/data/*/cache' . | comp | emit "§OUT"
            kill §TK 2>/dev/null; wait §TK 2>/dev/null
            sync; echo 3 > /proc/sys/vm/drop_caches 2>/dev/null
            if verify_tar "§OUT" && hashes "§P" "files.tar§EXT"; then echo "[files] verified"; else echo "[files] FAILED verification" >&2; FAILED="§FAILED files"; fi
            """.trimIndent() else ""}
            ${if (apps) """
            echo; echo "[apps] user apps: APKs and data ..."
            A="§P/apps"; mkdir -p "§A"; : > "§P/apps.txt"
            LIST=§(pm list packages -3 | sed 's/^package://' | sort)
            N=0; TOTAL=§(echo "§LIST" | wc -w | tr -d ' ')
            [ "§TOTAL" = 0 ] && { echo "[apps] no user apps found (is pm working as root?)" >&2; FAILED="§FAILED apps-list-empty"; }
            for pkg in §LIST; do
                N=§((N + 1)); echo "[apps] §N/§TOTAL §pkg"
                d="§A/§pkg"; mkdir -p "§d/apks"
                for f in §(pm path "§pkg" | sed 's/^package://'); do cp "§f" "§d/apks/" || FAILED="§FAILED apk:§pkg"; done
                if [ -d "/data/data/§pkg" ]; then
                    tar -cf - -C /data/data --exclude="§pkg/cache" --exclude="§pkg/code_cache" "§pkg" 2>/dev/null | comp | emit "§d/data.tar§EXT"
                    verify_tar "§d/data.tar§EXT" || { echo "[apps] §pkg: data failed verification" >&2; FAILED="§FAILED data:§pkg"; }
                fi
                if [ -d "/data/user_de/0/§pkg" ]; then
                    tar -cf - -C /data/user_de/0 --exclude="§pkg/cache" --exclude="§pkg/code_cache" "§pkg" 2>/dev/null | comp | emit "§d/de.tar§EXT"
                    verify_tar "§d/de.tar§EXT" || { echo "[apps] §pkg: device-encrypted data failed verification" >&2; FAILED="§FAILED de:§pkg"; }
                fi
                echo "§pkg §(dumpsys package "§pkg" 2>/dev/null | sed -n 's/^ *versionName=//p' | head -n 1)" >> "§P/apps.txt"
            done
            """.trimIndent() else ""}
            ${if (settings) """
            echo; echo "[settings] system settings, Wi-Fi, Bluetooth, root config ..."
            S="§P/settings"; mkdir -p "§S"
            for ns in system secure global; do settings list "§ns" > "§S/settings-§ns.txt" 2>/dev/null; done
            pm list packages -f > "§S/packages.txt" 2>/dev/null
            getprop > "§S/getprop.txt" 2>/dev/null
            for f in /data/misc/apexdata/com.android.wifi/WifiConfigStore.xml /data/misc/wifi/WifiConfigStore.xml /data/misc/bluedroid/bt_config.conf; do
                [ -f "§f" ] && cp "§f" "§S/§(echo "§f" | tr '/' '_')"
            done
            if [ -d /data/adb ]; then
                tar -cf - -C /data adb 2>/dev/null | comp | emit "§S/adb.tar§EXT"
                verify_tar "§S/adb.tar§EXT" || { echo "[settings] adb.tar failed verification" >&2; FAILED="§FAILED adb"; }
            fi
            echo "[settings] first-party Kaeru app preferences (excluding credentials/keystore) ..."
            K="§P/kaeru-configs"; mkdir -p "§K"
            for pkg in org.froggerpro.assistant org.froggerpro.launcher org.froggerpro.keyboard org.froggerpro.files org.froggerpro.glyph org.froggerpro.privacyaudit org.froggerpro.dolphy org.froggerpro.osint org.froggerpro.recon; do
                if [ -d "/data/data/§pkg/shared_prefs" ]; then
                    tar -cf - -C "/data/data/§pkg" shared_prefs 2>/dev/null | comp | emit "§K/§pkg.tar§EXT"
                    verify_tar "§K/§pkg.tar§EXT" || { echo "[settings] §pkg prefs failed verification" >&2; FAILED="§FAILED kaeru-cfg:§pkg"; }
                fi
            done
            if [ -f /data/local/kaeru/mode ]; then
                cp /data/local/kaeru/mode "§K/kaeru-mode.txt" 2>/dev/null
            fi
            """.trimIndent() else ""}
            {
                echo "KIND=phone"; echo "STAMP=§STAMP"; echo "COMPONENTS=${parts.sorted().joinToString(",")}"
                echo "COMPRESSED=§COMPRESS"; echo "FS=§FST"
                echo "DEVICE=§(getprop ro.product.device)"; echo "ROM=§(getprop ro.build.fingerprint)"
                echo "INTEGRITY=1"
            } > "§P/MANIFEST" || die "cannot write backup manifest"
            [ -z "§FAILED" ] && phone_hashes "§P" > "§P/INTEGRITY.sha256" || die "incomplete backup: §FAILED"
            sync
            echo
            if [ -n "§FAILED" ]; then echo "[backup] FINISHED WITH PROBLEMS:§FAILED" >&2; else echo "[backup] DONE: §P (everything verified)"; fi
            echo "[backup] ${ejectHint(volume)}"
            """.trimIndent()
        )
    }

    fun phoneRestoreScript(volume: Volume, b: PhoneBackup, files: Boolean, apps: Boolean, lockAfter: Boolean = false) =
        phoneRestoreCore(volume, b, files, apps) + lockTail(volume, lockAfter)

    private fun phoneRestoreCore(volume: Volume, b: PhoneBackup, files: Boolean, apps: Boolean): String {
        require(safeName(b.dir)) { "unsafe backup name" }
        return prelude(volume, compress = false, write = false) + "\n" + sh(
            """
            P="§BK/${b.dir}"
            [ ! -L "§P" ] && [ ! -L "§P/MANIFEST" ] || die "backup metadata is a symbolic link"
            [ -f "§P/MANIFEST" ] || die "no MANIFEST in §P"
            COMPRESS=§(sed -n 's/^COMPRESSED=//p' "§P/MANIFEST" | head -n 1); [ "§COMPRESS" = 1 ] || COMPRESS=0
            EXT=; [ "§COMPRESS" = 1 ] && EXT=.gz
            echo "[restore] backup ${b.dir} from §(sed -n 's/^DEVICE=//p' "§P/MANIFEST" | head -n 1), ROM §(sed -n 's/^ROM=//p' "§P/MANIFEST" | head -n 1)"
            echo "[restore] files: ${if (files) "yes" else "no"}, apps and app data: ${if (apps) "yes" else "no"}"
            if [ -e "§P/INTEGRITY.sha256" ] || grep -qx INTEGRITY=1 "§P/MANIFEST"; then
                [ -f "§P/INTEGRITY.sha256" ] && [ ! -L "§P/INTEGRITY.sha256" ] || die "missing backup checksums"
                (set -o pipefail; phone_hashes "§P" | cmp -s - "§P/INTEGRITY.sha256") || die "backup contents changed or incomplete"
                echo "[restore] all backup files verified"
            else
                ${confirm("Legacy backup without full checksums. Continue only if you trust this drive?")}
            fi
            ${confirm("Restore into this phone? Files with the same names are overwritten; app data of restored apps is replaced.")}
            FAILED=
            ${if (files) """
            echo; echo "[files] checking and restoring to /data/media/0 ..."
            if [ -f "§P/files.tar§EXT.sha256" ]; then verify_hashes "§P" "files.tar§EXT" >/dev/null 2>&1 || die "files archive checksum mismatch"; fi
            (set -o pipefail; readback "§P/files.tar§EXT" | decomp | tar -xf - -C /data/media/0) || FAILED="§FAILED files"
            restorecon -RF /data/media/0 2>/dev/null
            """.trimIndent() else ""}
            ${if (apps) """
            echo; echo "[apps] reinstalling missing apps and restoring their data ..."
            [ ! -L "§P/apps" ] || die "app backup folder is a symbolic link"
            # restore_dir <base> <pkg> <archive>: replace the app's data dir, keep its uid and SELinux label.
            restore_dir() {
                dd="§1/§2"
                [ ! -L "§dd" ] || return 1
                [ -d "§dd" ] || return 0
                (set -o pipefail
                    readback "§3" | decomp | tar -tf - --anchored --no-wildcards "§2" |
                        awk -v dir="§2/" '§0 == dir { found = 1 } END { exit !found }'
                ) || return 1
                UIDN=§(stat -c %u "§dd"); CTX=§(ls -dZ "§dd" | awk '{ print §1 }')
                am force-stop --user 0 "§2" 2>/dev/null || return 1
                find "§dd" -mindepth 1 -maxdepth 1 ! -name cache ! -name code_cache -exec rm -rf {} + 2>/dev/null
                (set -o pipefail; readback "§3" | decomp | tar -oxf - -C "§1" --anchored --no-wildcards "§2") || return 1
                chown -R "§UIDN:§UIDN" "§dd"
                for c in cache code_cache; do [ -d "§dd/§c" ] && chown -R "§UIDN:§((UIDN + 10000))" "§dd/§c"; done
                [ -n "§CTX" ] && chcon -hR "§CTX" "§dd" 2>/dev/null
                return 0
            }
            for d in "§P/apps"/*/; do
                [ -d "§d" ] || continue
                [ ! -L "§{d%/}" ] && [ ! -L "§{d}apks" ] || { FAILED="§FAILED linked-package-folder"; continue; }
                pkg=§(basename "§d")
                printf '%s\n' "§pkg" | grep -Eq '^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+§' || continue
                case "§pkg" in org.froggerpro.ryuheart|org.froggerpro.ryuheart.standalone)
                    echo "[apps] skipping §pkg (this app, restore its data by hand)"; continue ;;
                esac
                if ! pm path --user 0 "§pkg" >/dev/null 2>&1; then
                    set -- "§d"apks/*.apk
                    for apk do
                        [ -f "§apk" ] && [ ! -L "§apk" ] ||
                            { echo "[apps] §pkg: invalid APK input"; FAILED="§FAILED §pkg"; continue 2; }
                    done
                    if [ "§#" = 1 ]; then installer=install; else installer=install-multiple; fi
                    pm "§installer" --user 0 --pkg "§pkg" "§@" >/dev/null 2>&1 ||
                        { echo "[apps] §pkg: install failed"; FAILED="§FAILED §pkg"; continue; }
                    echo "[apps] §pkg installed"
                fi
                pm list packages -3 --user 0 "§pkg" | grep -Fxq "package:§pkg" ||
                    { echo "[apps] §pkg: skipping system or unavailable package"; continue; }
                ok=1
                for f in data.tar de.tar; do
                    if [ -f "§d§f§EXT" ] || ls "§d§f§EXT".part.* >/dev/null 2>&1; then
                        base=/data/data; [ "§f" = de.tar ] && base=/data/user_de/0
                        restore_dir "§base" "§pkg" "§d§f§EXT" || ok=0
                    fi
                done
                if [ "§ok" = 1 ]; then echo "[apps] §pkg restored"; else echo "[apps] §pkg: data restore failed"; FAILED="§FAILED §pkg"; fi
            done
            if [ -d "§P/kaeru-configs" ] && [ ! -L "§P/kaeru-configs" ]; then
                echo; echo "[kaeru-configs] restoring first-party Kaeru preferences (with .pre-restore rollback) ..."
                RB="/data/local/tmp/kaeru-pre-restore-§(date +%Y%m%d-%H%M%S)"
                mkdir -p "§RB" && chmod 700 "§RB"
                for pkg in org.froggerpro.assistant org.froggerpro.launcher org.froggerpro.keyboard org.froggerpro.files org.froggerpro.glyph org.froggerpro.privacyaudit org.froggerpro.dolphy org.froggerpro.osint org.froggerpro.recon; do
                    arc="§P/kaeru-configs/§pkg.tar§EXT"
                    [ -f "§arc" ] || continue
                    dd="/data/data/§pkg"
                    [ -d "§dd" ] && [ ! -L "§dd" ] || continue
                    UIDN=§(stat -c %u "§dd"); CTX=§(ls -dZ "§dd" | awk '{ print §1 }')
                    am force-stop --user 0 "§pkg" 2>/dev/null
                    [ -d "§dd/shared_prefs" ] && tar -cf "§RB/§pkg.tar" -C "§dd" shared_prefs 2>/dev/null
                    if (set -o pipefail; readback "§arc" | decomp | tar -oxf - -C "§dd" --anchored --no-wildcards shared_prefs); then
                        chown -R "§UIDN:§UIDN" "§dd/shared_prefs"
                        [ -n "§CTX" ] && chcon -hR "§CTX" "§dd/shared_prefs" 2>/dev/null
                        echo "[kaeru-configs] §pkg restored"
                    else
                        echo "[kaeru-configs] §pkg failed, rolling back" >&2
                        [ -f "§RB/§pkg.tar" ] && tar -oxf "§RB/§pkg.tar" -C "§dd" 2>/dev/null && chown -R "§UIDN:§UIDN" "§dd/shared_prefs"
                        FAILED="§FAILED kaeru-cfg:§pkg"
                    fi
                done
                echo "[kaeru-configs] pre-restore rollback copies kept in §RB"
            fi
            """.trimIndent() else ""}
            sync
            echo
            if [ -n "§FAILED" ]; then echo "[restore] FINISHED WITH PROBLEMS:§FAILED" >&2; else echo "[restore] DONE"; fi
            echo "[restore] Reboot the phone so restored apps and files are picked up cleanly."
            """.trimIndent()
        )
    }
}

// ---------------------------------------------------------------------- UI

/**
 * "Backup to USB" panel on the Linux > Backup page: pick the drive, then back up or restore a chroot
 * image or the phone. Every action opens a terminal tab with the script, so progress and the
 * y/N confirmations are visible and Ctrl-C stops it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UsbBackupCard(model: AppModel) {
    val scope = rememberCoroutineScope()
    val isRoot = model.rootOk.value == true
    var volumes by remember { mutableStateOf<List<UsbBackup.Volume>>(emptyList()) }
    var disks by remember { mutableStateOf<List<UsbBackup.Disk>>(emptyList()) }
    var diskSel by rememberSaveable { mutableStateOf("") }
    var encOnly by rememberSaveable { mutableStateOf(true) }
    var lockAfter by rememberSaveable { mutableStateOf(true) }
    var setupDisk by remember { mutableStateOf<UsbBackup.Disk?>(null) }
    var selected by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var selectedChrootIds by rememberSaveable { mutableStateOf(Chroot.KALI.id) }
    var chrootsInitialized by rememberSaveable { mutableStateOf(false) }
    var compress by rememberSaveable { mutableStateOf(true) }
    var wFiles by rememberSaveable { mutableStateOf(true) }
    var wApps by rememberSaveable { mutableStateOf(true) }
    var wSettings by rememberSaveable { mutableStateOf(true) }
    var found by remember { mutableStateOf<UsbBackup.Found?>(null) }
    var dialog by remember { mutableStateOf("") } // "chroot" | "phone" | ""
    var rFiles by rememberSaveable { mutableStateOf(true) }
    var rApps by rememberSaveable { mutableStateOf(false) }

    // Once an encrypted drive is around (a LUKS disk or an unlocked one), plain drives are hidden
    // so a backup cannot land unencrypted by accident. "Show plain drives" turns that off.
    val encKnown = disks.any { it.isLuks } || volumes.any { it.encrypted }
    val visible = if (encOnly && encKnown) volumes.filter { it.encrypted } else volumes
    val vol = visible.firstOrNull { it.mount == selected }
    val disk = disks.firstOrNull { it.name == diskSel }
    val encMounted = volumes.any { it.encrypted }

    fun detect() {
        scope.launch {
            busy = true
            volumes = UsbBackup.detect()
            disks = UsbBackup.detectDisks()
            if (disks.none { it.name == diskSel }) diskSel = disks.firstOrNull()?.name.orEmpty()
            searched = true
            busy = false
        }
    }

    LaunchedEffect(visible) {
        if (visible.none { it.mount == selected }) selected = visible.firstOrNull()?.mount.orEmpty()
    }

    fun openTerminal(title: String, script: String) {
        Sessions.open(title, script)
        model.go(Page.TERMINAL)
    }

    fun withVolume(block: (UsbBackup.Volume) -> Unit) {
        val v = vol
        if (v == null) model.message.value =
            if (encKnown && encOnly) "Unlock the encrypted drive first (USB drive section above)."
            else "Plug in a USB drive and tap Find USB drive first."
        else block(v)
    }

    fun withTools(block: (String) -> Unit) {
        val d = model.toolsDir.value
        if (d == null) model.message.value = "Chroot tools not found. Is root granted to RyuHeart in KernelSU-Next?"
        else block(d)
    }

    fun openList(kind: String) {
        withVolume { v ->
            scope.launch {
                busy = true
                found = UsbBackup.scan(v)
                busy = false
                dialog = kind
            }
        }
    }

    LaunchedEffect(model.rootOk.value) { if (model.rootOk.value == true) detect() }

    Panel(
        title = "Backup to USB",
        subtitle = "Encrypted LUKS2 or plain OTG backup",
        icon = Icons.Default.Usb,
        tone = if (encMounted) Tone.GOOD else if (encKnown) Tone.WARN else null,
        action = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (encMounted) StatusPill("LUKS2 Open", KaeruTokens.Emerald)
                else if (encKnown) StatusPill("Locked", KaeruTokens.Amber)
                TextButton(enabled = isRoot && !busy, onClick = { detect() }) { Text("Find") }
            }
        },
    ) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (!isRoot) {
            Text(
                "Needs root (KernelSU) to read chroot images and app data and to write to the drive.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Panel
        }
        // ---- the disks Android sees on the USB bus (never the phone's own storage)
        for (d in disks) {
            FlowRow(verticalArrangement = Arrangement.spacedBy(2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = d.name == diskSel,
                    onClick = { diskSel = d.name },
                    label = {
                        Text(
                            "${d.name} · ${d.model} · ${bytes(d.bytes)} · " +
                                if (d.isLuks) "encrypted" else if (d.inUse) "in use by Android" else "plain",
                        )
                    },
                )
            }
        }
        if (disk != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (encMounted) {
                    Button(onClick = { openTerminal("Lock backup drive", UsbBackup.encryptedLockScript()) }) { Text("Lock drive") }
                } else if (disk.isLuks && !disk.inUse) {
                    Button(onClick = { openTerminal("Unlock backup drive", UsbBackup.encryptedUnlockScript(disk)) }) { Text("Unlock ${disk.name}") }
                } else if (!disk.isLuks && !disk.inUse) {
                    OutlinedButton(onClick = { setupDisk = disk }) { Text("Set up encrypted drive...") }
                }
            }
            if (disk.inUse && !encMounted) {
                Text(
                    "Android has ${disk.name} mounted. Eject it in Android's storage settings, then tap Find USB drive.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (encKnown) {
            CheckRow("Only use the encrypted drive (hide plain drives)", encOnly) { encOnly = it }
        }
        if (visible.isEmpty()) {
            Text(
                when {
                    !searched -> "Looking for a USB drive..."
                    encKnown && encOnly -> "The encrypted drive is locked. Tap Unlock to use it."
                    disks.isNotEmpty() -> "Set up the drive above, or let Android mount it as a normal volume (unlock it in the notification if asked), then tap Find USB drive."
                    else -> "No USB drive found. Plug it in through OTG and let Android mount it (unlock it in the notification if asked), then tap Find USB drive."
                },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (v in visible) FilterChip(
                    selected = v.mount == selected,
                    onClick = { selected = v.mount },
                    label = { Text("${v.label} · ${v.fs} · ${bytes(v.freeKb * 1024)} free") },
                )
            }
            if (vol?.isFat == true) {
                Text(
                    "This drive is FAT32: files over 4 GB are written in 4 GB parts (slower to handle). exFAT or ext4 avoids that.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (vol?.encrypted == true) {
            CheckRow("Lock the drive when finished", lockAfter) { lockAfter = it }
        }
        CheckRow("Compress (gzip, smaller but slower)", compress) { compress = it }
        Text(
            if (vol?.encrypted == true)
                "This drive is encrypted (LUKS2, AES-256). You type the passphrase in the terminal; it is never stored. Lose it and the backups are gone. Every backup is read back and checked before it counts as done."
            else
                "Backups on a plain drive are not encrypted and can hold passwords and app data. Keep the drive safe. Every backup is read back and checked before it counts as done.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        HorizontalDivider(Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
        val installedChroots = Chroot.values().filter { model.status[it]?.exists == true }
        LaunchedEffect(installedChroots) {
            if (!chrootsInitialized && installedChroots.isNotEmpty()) {
                selectedChrootIds = installedChroots.joinToString(",") { it.id }
                chrootsInitialized = true
            }
        }
        val selectedSet = selectedChrootIds.split(',').mapNotNull { id ->
            Chroot.values().firstOrNull { it.id == id }
        }.toSet()
        val readySelected = Chroot.values().filter { it in selectedSet && model.status[it]?.exists == true }
        val allInstalledSelected = installedChroots.isNotEmpty() && installedChroots.all { it in selectedSet }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Linux environments", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.asHeading().weight(1f))
            if (installedChroots.size > 1) {
                TextButton(onClick = {
                    selectedChrootIds = if (allInstalledSelected) "" else installedChroots.joinToString(",") { it.id }
                }) {
                    Text(if (allInstalledSelected) "Clear" else "Select all (${installedChroots.size})")
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (c in Chroot.values()) {
                val hasImg = model.status[c]?.exists == true
                val picked = c in selectedSet
                FilterChip(
                    selected = picked,
                    enabled = hasImg || picked,
                    onClick = {
                        val next = if (picked) selectedSet - c else selectedSet + c
                        selectedChrootIds = next.joinToString(",") { it.id }
                    },
                    label = { Text(if (hasImg) c.label else "${c.label} (not installed)") },
                )
            }
        }
        if (installedChroots.isEmpty()) {
            Text("No chroot images installed on this phone yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (readySelected.isEmpty()) {
            Text("Select one or more installed chroots to back up.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val backupLabel = when (readySelected.size) {
            0 -> "Back up chroots"
            1 -> "Back up ${readySelected.first().label}"
            installedChroots.size -> "Back up all ${readySelected.size} chroots"
            else -> "Back up ${readySelected.size} chroots"
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = vol != null && readySelected.isNotEmpty(), onClick = {
                withVolume { v -> withTools { d ->
                    val title = if (readySelected.size == 1) "Backup ${readySelected.first().label}" else "Backup ${readySelected.size} chroots"
                    openTerminal(title, UsbBackup.chrootsBackupScript(v, readySelected, d, compress, lockAfter))
                } }
            }) { Text(backupLabel) }
            OutlinedButton(enabled = vol != null, onClick = { openList("chroot") }) { Text("Restore a chroot...") }
        }

        HorizontalDivider(Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Text("Phone", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.asHeading())
        CheckRow("My files (internal storage: photos, downloads, documents)", wFiles) { wFiles = it }
        CheckRow("Apps and their data (user-installed)", wApps) { wApps = it }
        CheckRow("Settings, Wi-Fi, Bluetooth and root config (saved, restored by hand)", wSettings) { wSettings = it }
        val parts = buildSet {
            if (wFiles) add(UsbBackup.FILES)
            if (wApps) add(UsbBackup.APPS)
            if (wSettings) add(UsbBackup.SETTINGS)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = vol != null && parts.isNotEmpty(), onClick = {
                withVolume { v -> openTerminal("Backup phone", UsbBackup.phoneBackupScript(v, parts, compress, lockAfter)) }
            }) { Text("Back up phone") }
            OutlinedButton(enabled = vol != null, onClick = { openList("phone") }) { Text("Restore phone...") }
        }
    }

    setupDisk?.let { d ->
        KaeruAlertDialog(
            onDismissRequest = { setupDisk = null },
            icon = {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(KaeruTokens.Crimson.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Warning, null, tint = KaeruTokens.Crimson, modifier = Modifier.size(20.dp))
                }
            },
            title = { Text("Erase ${d.name} and encrypt it?", fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "This erases EVERYTHING on ${d.model} (${bytes(d.bytes)}) and turns it into an encrypted backup drive (LUKS2). " +
                        "Next you choose a passphrase in the terminal and type the disk name to confirm. " +
                        "Lose the passphrase and the backups cannot be recovered.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    setupDisk = null
                    openTerminal("Set up encrypted drive", UsbBackup.encryptedSetupScript(d))
                }) { Text("Continue in terminal") }
            },
            dismissButton = { TextButton(onClick = { setupDisk = null }) { Text("Cancel") } },
        )
    }

    val f = found
    if (dialog == "chroot" && f != null) {
        AlertDialog(
            onDismissRequest = { dialog = "" },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(14.dp),
            icon = {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(KaeruTokens.Cyan.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Restore, null, tint = KaeruTokens.Cyan, modifier = Modifier.size(20.dp))
                }
            },
            title = { Text("Restore a chroot", fontWeight = FontWeight.SemiBold) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (f.chroots.isEmpty()) Text("No chroot backups on this drive.")
                    for (b in f.chroots) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                                .listAction("Restore this backup") {
                                    dialog = ""
                                    withVolume { v -> withTools { d ->
                                        openTerminal("Restore ${b.chroot}", UsbBackup.chrootRestoreScript(v, b, d, lockAfter))
                                    } }
                                }.padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Text(b.name, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(3.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                StatusPill(b.chroot, KaeruTokens.Cyan)
                                Text("${b.stamp} · ${bytes(b.bytes)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { dialog = "" }) { Text("Close") } },
        )
    }
    if (dialog == "phone" && f != null) {
        AlertDialog(
            onDismissRequest = { dialog = "" },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(14.dp),
            icon = {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(KaeruTokens.Emerald.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Restore, null, tint = KaeruTokens.Emerald, modifier = Modifier.size(20.dp))
                }
            },
            title = { Text("Restore the phone", fontWeight = FontWeight.SemiBold) },
            text = {
                Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CheckRow("Files", rFiles) { rFiles = it }
                    CheckRow("Apps and app data (reinstalls missing apps)", rApps) { rApps = it }
                    Text("Tap a backup to start. You get a final y/N question in the terminal.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    if (f.phones.isEmpty()) Text("No phone backups on this drive.")
                    for (b in f.phones) {
                        val canFiles = UsbBackup.FILES in b.components
                        val canApps = UsbBackup.APPS in b.components
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                                .listAction("Restore this backup") {
                                    val doFiles = rFiles && canFiles
                                    val doApps = rApps && canApps
                                    if (!doFiles && !doApps) {
                                        model.message.value = "Nothing to restore: this backup has " + b.components.joinToString(", ").ifBlank { "nothing" } + "."
                                    } else {
                                        dialog = ""
                                        withVolume { v -> openTerminal("Restore phone", UsbBackup.phoneRestoreScript(v, b, doFiles, doApps, lockAfter)) }
                                    }
                                }.padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Text(b.dir, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(3.dp))
                            Text(
                                "${b.stamp} · has: " + b.components.joinToString(", ").ifBlank { "?" },
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { dialog = "" }) { Text("Close") } },
        )
    }
}
