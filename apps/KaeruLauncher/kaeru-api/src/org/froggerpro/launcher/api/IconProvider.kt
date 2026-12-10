// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.api

/** Icon appearance. Shapes: "circle", "squircle", "square", "teardrop". */
interface IconProvider {
    fun setIconPack(pkg: String?)
    fun setShape(shape: String)

    companion object {
        val SHAPES = listOf("circle", "squircle", "square", "teardrop")
    }
}
