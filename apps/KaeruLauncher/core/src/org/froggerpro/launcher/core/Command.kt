// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

/** A parsed terminal line. [Bridge] carries a RyuHeart bridge action string; never "burn". */
sealed class Command {
    data class Launch(val app: AppEntry) : Command()
    data class Bridge(val action: String) : Command()
    object ShowBurnButton : Command()
    data class AliasSet(val name: String, val target: String) : Command()
    data class AliasRemove(val name: String) : Command()
    object AliasList : Command()
    data class Settings(val panel: String) : Command()
    object Torch : Command()
    object Clear : Command()
    object Help : Command()
    object Status : Command()
    data class Unknown(val text: String) : Command()
}
