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
    data class Calc(val expr: String) : Command()
    data class Encode(val codec: String, val mode: String, val text: String) : Command()
    data class Hash(val algo: String, val text: String) : Command()
    object Uuid : Command()
    data class Pass(val length: Int) : Command()
    data class Defang(val text: String) : Command()
    data class Refang(val text: String) : Command()
    data class Cidr(val spec: String) : Command()
    data class Clip(val action: String) : Command()
    data class Glyph(val cue: String) : Command()
    data class Note(val action: String, val text: String) : Command()
    object Sys : Command()
    data class Timer(val seconds: Int) : Command()
    data class Port(val number: Int) : Command()
    data class AppInfo(val query: String, val app: AppEntry?) : Command()
    data class AppSearch(val query: String, val matches: List<AppEntry>) : Command()
    data class Unknown(val text: String) : Command()
}
