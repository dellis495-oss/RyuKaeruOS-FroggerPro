# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: Apache-2.0
# Source-built stock boot drivers plus USB/storage roots, with their symbol dependencies.
# This list contains no stock kernel binaries.
BOOT_KERNEL_MODULES := \
    arm_smmu.ko \
    bcl_pmic5.ko \
    cambistmclkcc-sun.ko \
    cambistmclkcc-tuna.ko \
    camcc-kera.ko \
    camcc-sun.ko \
    camcc-tuna.ko \
    clk-dummy.ko \
    clk-qcom.ko \
    clk-rpmh.ko \
    cmd-db.ko \
    cpu_hotplug.ko \
    cpu_phys_log_map.ko \
    cpucp_fast.ko \
    cqhci.ko \
    crm-v2.ko \
    dcc_v2.ko \
    dcvs_fp.ko \
    debug-regulator.ko \
    debug_symbol.ko \
    dispcc-sun.ko \
    dispcc-tuna.ko \
    dwc3-msm.ko \
    eud.ko \
    evacc-sun.ko \
    gcc-kera.ko \
    gcc-sun.ko \
    gcc-tuna.ko \
    gdsc-regulator.ko \
    gh_arm_drv.ko \
    gh_dbl.ko \
    gh_msgq.ko \
    gh_rm_drv.ko \
    gh_virt_wdt.ko \
    gic_intr_routing.ko \
    gpucc-kera.ko \
    gpucc-sun.ko \
    gpucc-tuna.ko \
    gunyah_loader.ko \
    icc-bcm-voter.ko \
    icc-debug.ko \
    icc-rpmh.ko \
    iommu-logger.ko \
    llcc-qcom.ko \
    mdt_loader.ko \
    mem_buf.ko \
    mem_buf_dev.ko \
    mem_buf_msgq.ko \
    memory_dump_v2.ko \
    minidump.ko \
    msm_dma_iommu_mapping.ko \
    msm_qmp.ko \
    nothing_error_report.ko \
    nothing_restart_handler.ko \
    nothing_virtual_ntc.ko \
    nothing_writeback_kmsg.ko \
    nvmem_qcom-spmi-sdam.ko \
    nvmem_qfprom.ko \
    panel_event_notifier.ko \
    pdr_interface.ko \
    phy-msm-m31-eusb2.ko \
    phy-msm-ssusb-qmp.ko \
    phy-qcom-ufs-qmp-v4-niobe.ko \
    phy-qcom-ufs-qmp-v4-sun.ko \
    phy-qcom-ufs-qrbtc-sdm845.ko \
    phy-qcom-ufs.ko \
    pinctrl-kera.ko \
    pinctrl-msm.ko \
    pinctrl-sun.ko \
    pinctrl-tuna.ko \
    pmic-pon-log.ko \
    proxy-consumer.ko \
    qcom-cpufreq-hw.ko \
    qcom-cpufreq-thermal.ko \
    qcom-dcvs.ko \
    qcom-dload-mode.ko \
    qcom-ipcc.ko \
    qcom-pdc.ko \
    qcom-pmu-lib.ko \
    qcom-reboot-reason.ko \
    qcom-scm.ko \
    qcom-spmi-pmic.ko \
    qcom_aoss.ko \
    qcom_cpu_vendor_hooks.ko \
    qcom_cpucp.ko \
    qcom_dma_heaps.ko \
    qcom_dynamic_ramoops.ko \
    qcom_glink.ko \
    qcom_glink_smem.ko \
    qcom_hwspinlock.ko \
    qcom_ice.ko \
    qcom_iommu_util.ko \
    qcom_ipc_logging.ko \
    qcom_llcc_pmu.ko \
    qcom_logbuf_boot_log.ko \
    qcom_logbuf_vendor_hooks.ko \
    qcom_rpmh.ko \
    qcom_scmi_client.ko \
    qcom_scmi_vendor.ko \
    qcom_smd.ko \
    qcom_tsens.ko \
    qcom_wdt_core.ko \
    qfprom-sys.ko \
    qmi_helpers.ko \
    qnoc-kera.ko \
    qnoc-qos.ko \
    qnoc-sun.ko \
    qnoc-tuna.ko \
    qrtr-gunyah.ko \
    qrtr.ko \
    qti-regmap-debugfs.ko \
    qti_battery_charger.ko \
    qti_pmic_glink.ko \
    qti_thermal_vendor_hooks.ko \
    redriver.ko \
    repeater-qti-pmic-eusb2.ko \
    repeater.ko \
    rpmh-regulator.ko \
    rproc_qcom_common.ko \
    rtc-pm8xxx.ko \
    sched-walt.ko \
    sdhci-msm.ko \
    secure_buffer.ko \
    sg.ko \
    smem.ko \
    socinfo.ko \
    spmi-pmic-arb.ko \
    stub-regulator.ko \
    tcsrcc-sun.ko \
    tcsrcc-tuna.ko \
    thermal_minidump.ko \
    thermal_pause.ko \
    ucsi_qti_glink.ko \
    ufs-qcom.ko \
    ufshcd-crypto-qti.ko \
    videocc-sun.ko \
    wcd_usbss_i2c.ko \
    zram.ko \
    zsmalloc.ko

RECOVERY_KERNEL_MODULES := $(BOOT_KERNEL_MODULES)

# Preserve stock boot order; modprobe resolves symbol dependencies.
BOARD_VENDOR_RAMDISK_KERNEL_MODULES_LOAD := \
    qcom_dynamic_ramoops.ko \
    gh_arm_drv.ko \
    sched-walt.ko \
    qcom_ipc_logging.ko \
    zsmalloc.ko \
    qcom-pdc.ko \
    phy-qcom-ufs.ko \
    phy-qcom-ufs-qmp-v4-niobe.ko \
    phy-qcom-ufs-qmp-v4-sun.ko \
    phy-qcom-ufs-qrbtc-sdm845.ko \
    pinctrl-msm.ko \
    pinctrl-tuna.ko \
    pinctrl-kera.ko \
    pinctrl-sun.ko \
    clk-qcom.ko \
    clk-dummy.ko \
    gdsc-regulator.ko \
    clk-rpmh.ko \
    dispcc-tuna.ko \
    gcc-sun.ko \
    gcc-kera.ko \
    gcc-tuna.ko \
    gpucc-tuna.ko \
    gpucc-kera.ko \
    cambistmclkcc-tuna.ko \
    camcc-tuna.ko \
    tcsrcc-tuna.ko \
    camcc-kera.ko \
    camcc-sun.ko \
    evacc-sun.ko \
    gpucc-sun.ko \
    dispcc-sun.ko \
    cambistmclkcc-sun.ko \
    tcsrcc-sun.ko \
    videocc-sun.ko \
    qcom_aoss.ko \
    cmd-db.ko \
    crm-v2.ko \
    mdt_loader.ko \
    qcom_rpmh.ko \
    smem.ko \
    socinfo.ko \
    cpu_phys_log_map.ko \
    dcc_v2.ko \
    qcom_wdt_core.ko \
    llcc-qcom.ko \
    memory_dump_v2.ko \
    minidump.ko \
    qcom_logbuf_vendor_hooks.ko \
    qcom_logbuf_boot_log.ko \
    gic_intr_routing.ko \
    qcom_ice.ko \
    qcom-pmu-lib.ko \
    dcvs_fp.ko \
    qcom-dcvs.ko \
    qcom_scmi_client.ko \
    qcom_cpucp.ko \
    cpucp_fast.ko \
    mem_buf.ko \
    mem_buf_dev.ko \
    mem_buf_msgq.ko \
    secure_buffer.ko \
    qcom_cpu_vendor_hooks.ko \
    pmic-pon-log.ko \
    debug_symbol.ko \
    qfprom-sys.ko \
    proxy-consumer.ko \
    rpmh-regulator.ko \
    stub-regulator.ko \
    debug-regulator.ko \
    arm_smmu.ko \
    msm_dma_iommu_mapping.ko \
    qcom_iommu_util.ko \
    iommu-logger.ko \
    qti-regmap-debugfs.ko \
    zram.ko \
    qcom-spmi-pmic.ko \
    qcom_dma_heaps.ko \
    sg.ko \
    spmi-pmic-arb.ko \
    rtc-pm8xxx.ko \
    qcom-dload-mode.ko \
    qcom-reboot-reason.ko \
    qti_thermal_vendor_hooks.ko \
    qcom_tsens.ko \
    bcl_pmic5.ko \
    cpu_hotplug.ko \
    thermal_pause.ko \
    thermal_minidump.ko \
    qcom-cpufreq-hw.ko \
    qcom-cpufreq-thermal.ko \
    sdhci-msm.ko \
    cqhci.ko \
    ufs-qcom.ko \
    ufshcd-crypto-qti.ko \
    qcom_scmi_vendor.ko \
    qcom-scm.ko \
    qcom-ipcc.ko \
    msm_qmp.ko \
    qcom_hwspinlock.ko \
    gh_virt_wdt.ko \
    gh_dbl.ko \
    gh_msgq.ko \
    gh_rm_drv.ko \
    gunyah_loader.ko \
    qcom_llcc_pmu.ko \
    nvmem_qfprom.ko \
    nvmem_qcom-spmi-sdam.ko \
    icc-bcm-voter.ko \
    icc-rpmh.ko \
    qnoc-sun.ko \
    qnoc-kera.ko \
    qnoc-tuna.ko \
    qnoc-qos.ko \
    icc-debug.ko \
    nothing_writeback_kmsg.ko \
    nothing_restart_handler.ko \
    nothing_error_report.ko \
    nothing_virtual_ntc.ko \
    qrtr.ko \
    qrtr-gunyah.ko \
    eud.ko \
    repeater-qti-pmic-eusb2.ko \
    phy-msm-m31-eusb2.ko \
    phy-msm-ssusb-qmp.ko \
    dwc3-msm.ko \
    qti_battery_charger.ko \
    ipclite.ko

BOARD_RECOVERY_KERNEL_MODULES_LOAD := $(BOARD_VENDOR_RAMDISK_KERNEL_MODULES_LOAD)

# Remaining Sun drivers are loaded once vendor_dlkm is mounted.
# Omit drivers absent from this source configuration (some are built in).
BOARD_VENDOR_KERNEL_MODULES_LOAD := \
    arm_smmu.ko \
    gic_intr_routing.ko \
    iommu-logger.ko \
    phy-qcom-ufs.ko \
    phy-qcom-ufs-qmp-v4-niobe.ko \
    phy-qcom-ufs-qmp-v4-sun.ko \
    phy-qcom-ufs-qrbtc-sdm845.ko \
    llcc-qcom.ko \
    cpu_phys_log_map.ko \
    mem_buf.ko \
    mem_buf_dev.ko \
    mem_buf_msgq.ko \
    msm_dma_iommu_mapping.ko \
    qcom-pdc.ko \
    dcc_v2.ko \
    thermal_minidump.ko \
    debug_symbol.ko \
    minidump.ko \
    qcom_logbuf_vendor_hooks.ko \
    qcom_logbuf_boot_log.ko \
    memory_dump_v2.ko \
    qcom-dload-mode.ko \
    pinctrl-msm.ko \
    pinctrl-sun.ko \
    qti_thermal_vendor_hooks.ko \
    pinctrl-tuna.ko \
    pinctrl-kera.ko \
    qcom_tsens.ko \
    qcom_dma_heaps.ko \
    qcom_iommu_util.ko \
    qcom-reboot-reason.ko \
    qcom-scm.ko \
    clk-dummy.ko \
    cmd-db.ko \
    qcom_rpmh.ko \
    clk-qcom.ko \
    qcom_cpu_vendor_hooks.ko \
    sched-walt.ko \
    thermal_pause.ko \
    cpu_hotplug.ko \
    debug-regulator.ko \
    proxy-consumer.ko \
    rpmh-regulator.ko \
    spmi-pmic-arb.ko \
    qti-regmap-debugfs.ko \
    qcom-spmi-pmic.ko \
    nvmem_qcom-spmi-sdam.ko \
    rtc-pm8xxx.ko \
    pmic-pon-log.ko \
    gcc-sun.ko \
    gcc-tuna.ko \
    gcc-kera.ko \
    gpucc-kera.ko \
    gpucc-sun.ko \
    gpucc-tuna.ko \
    secure_buffer.ko \
    dispcc-sun.ko \
    dispcc-tuna.ko \
    camcc-kera.ko \
    camcc-sun.ko \
    camcc-tuna.ko \
    evacc-sun.ko \
    stub-regulator.ko \
    tcsrcc-sun.ko \
    tcsrcc-tuna.ko \
    sg.ko \
    gdsc-regulator.ko \
    cqhci.ko \
    sdhci-msm.ko \
    smem.ko \
    socinfo.ko \
    icc-bcm-voter.ko \
    icc-debug.ko \
    icc-rpmh.ko \
    qcom_cpucp.ko \
    cpucp_fast.ko \
    qcom_scmi_vendor.ko \
    qcom_scmi_client.ko \
    dcvs_fp.ko \
    qcom-dcvs.ko \
    qcom_llcc_pmu.ko \
    qcom-pmu-lib.ko \
    qcom-ipcc.ko \
    qnoc-kera.ko \
    qnoc-qos.ko \
    qnoc-sun.ko \
    qnoc-tuna.ko \
    qcom_ipc_logging.ko \
    qcom_hwspinlock.ko \
    qrtr.ko \
    qcom_aoss.ko \
    msm_qmp.ko \
    ufshcd-crypto-qti.ko \
    qcom_ice.ko \
    ufs-qcom.ko \
    gh_arm_drv.ko \
    gh_dbl.ko \
    gh_msgq.ko \
    gh_rm_drv.ko \
    gunyah_loader.ko \
    mdt_loader.ko \
    cambistmclkcc-sun.ko \
    cambistmclkcc-tuna.ko \
    videocc-sun.ko \
    clk-rpmh.ko \
    crm-v2.ko \
    qcom_wdt_core.ko \
    qcom-cpufreq-thermal.ko \
    gh_virt_wdt.ko \
    bcl_pmic5.ko \
    qcom-cpufreq-hw.ko \
    nothing_writeback_kmsg.ko \
    nothing_virtual_ntc.ko \
    nothing_error_report.ko \
    nvmem_qfprom.ko \
    qfprom-sys.ko \
    nothing_restart_handler.ko

# Source-built peripheral modules used by the working hardware inventory.
BOARD_VENDOR_KERNEL_MODULES_LOAD += msm-mmrm.ko msm_hw_fence.ko msm_ext_display.ko sync_fence.ko hdcp_qseecom_dlkm.ko qseecom_dlkm.ko smcinvoke_dlkm.ko smmu_proxy_dlkm.ko
include $(DEVICE_PATH)/configs/kernel/source-audio-modules.mk

# Source-built display, camera, DSP, touch and synchronization drivers.
# qti-fixed-regulator must precede msm_drm: the panel finds dvdd_en by name (no
# dvdd_en-supply phandle, same as stock), so if dvdd_en isn't registered yet the
# panel gets a dummy supply and regulator_late_cleanup cuts panel power.
BOARD_VENDOR_KERNEL_MODULES_LOAD += qti-fixed-regulator.ko focaltech_fts.ko msm_drm.ko frpc-adsprpc.ko msm_kgsl.ko synx-driver.ko ipclite.ko ipclite_test.ko msm_video.ko camera.ko aw37004-regulator.ko sgm38120-regulator.ko wl28681-regulator.ko goodix_fp.ko haptic.ko stm_nfc_i2c.ko stm_st54se_gpio.ko spcom.ko spss_utils.ko msm-eva.ko

# Populate system_dlkm with the GKI modules matching the reference image layout.
SYSTEM_KERNEL_MODULES := $(shell cat $(DEVICE_PATH)/configs/kernel/system-modules.load)
BOARD_SYSTEM_KERNEL_MODULES_LOAD := $(SYSTEM_KERNEL_MODULES)

# Source-built wireless platform, mailbox and Bluetooth dependencies.
BOARD_VENDOR_KERNEL_MODULES_LOAD += smem-mailbox.ko cnss_nl.ko cnss_prealloc.ko cnss_utils.ko icnss2.ko wlan_firmware_service.ko btfm_slim_codec.ko btfmcodec.ko bt_fm_swr.ko btpower.ko radio-i2c-rtc6226-qca.ko

# Source-built IPA and RMNET, ordered after the memory provider.
BOARD_VENDOR_KERNEL_MODULES_LOAD += rmnet_mem.ko gsim.ko ipam.ko ipanetm.ko rmnet_core.ko rmnet_ctl.ko rmnet_sch.ko rmnet_aps.ko rmnet_offload.ko rmnet_perf_tether.ko rmnet_shs.ko rmnet_perf.ko rmnet_wlan.ko

BOARD_VENDOR_KERNEL_MODULES_LOAD += qca_cld3_qca6750.ko

include $(DEVICE_PATH)/configs/kernel/source-early-modules.mk

# Load the source-built Glyph Matrix controller for the vendor lights service.
BOARD_VENDOR_KERNEL_MODULES_LOAD += leds-aw20144.ko

# Include the remaining stock vendor_dlkm platform modules (I2C/SPI/UART/PMIC/
# remoteproc/QRTR/PCIe/AMOLED/cfg80211/mac80211/etc.) so vendor_modprobe.sh loads
# them after /vendor and /vendor/firmware_mnt are mounted, rather than in
# first-stage vendor_boot ramdisk.
WORKING_VENDOR_MODULES_LOAD := $(filter-out awinic_haptic.ko,$(shell cat $(DEVICE_PATH)/configs/kernel/vendor-modules.load))
BOARD_VENDOR_KERNEL_MODULES_LOAD += $(filter-out $(BOARD_VENDOR_KERNEL_MODULES_LOAD),$(WORKING_VENDOR_MODULES_LOAD))
