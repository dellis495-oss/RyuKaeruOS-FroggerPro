// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart.red

enum class TargetType { IP, CIDR, URL, DOMAIN }

enum class Step { RECON, DISCOVER, SCAN, WEB, ACCESS, CRACK }

enum class Severity { INFO, LOW, MEDIUM, HIGH, CRITICAL }

data class Service(
    val host: String,
    val port: Int,
    val proto: String,
    val name: String,
    val product: String,
    val version: String,
)

data class Finding(
    val id: String,
    val targetId: String,
    val severity: Severity,
    val title: String,
    val note: String,
    val evidence: String?,
    val at: Long,
)

data class RunRecord(
    val targetId: String,
    val step: Step,
    val tool: String,
    val command: String,
    val outputPath: String,
    val at: Long,
)

data class Target(
    val id: String,
    val value: String,
    val type: TargetType,
    val completed: Set<Step> = emptySet(),
    val services: List<Service> = emptyList(),
    val suggested: List<String> = emptyList(),
    val parsedFiles: Set<String> = emptySet(),
    val parentId: String? = null,
)

data class Engagement(
    val id: String,
    val name: String,
    val scope: List<String>,
    val roe: String,
    val createdAt: Long,
    val targets: List<Target> = emptyList(),
    val findings: List<Finding> = emptyList(),
    val runs: List<RunRecord> = emptyList(),
)
