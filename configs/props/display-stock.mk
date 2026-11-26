# Display / SurfaceFlinger / brightness props from stock vendor+odm build.prop
# (FroggerPro_C5.0-261021-1625). Without them SurfaceFlinger stays at 60 Hz with no
# content-based refresh switching, HDR/wide colour are off, and the brightness curve is AOSP default.
# Deviation from stock: content detection is OFF so SurfaceFlinger stays at the top of the
# allowed range, which FroggerFrameworkOverlay locks to 120 Hz (default + peak). The display
# driver only enables under-display fingerprint LHBM at exactly 120 fps, and every rate switch
# on this rm69260 panel risks the AOD brightness-recovery flicker (see roadmap 2026-11-19).
PRODUCT_VENDOR_PROPERTIES += \
    ro.surface_flinger.clear_slots_with_set_layer_buffer=false \
    ro.surface_flinger.force_hwc_copy_for_virtual_displays=true \
    ro.surface_flinger.has_HDR_display=true \
    ro.surface_flinger.has_wide_color_display=true \
    ro.surface_flinger.max_frame_buffer_acquired_buffers=3 \
    ro.surface_flinger.max_virtual_display_dimension=4096 \
    ro.surface_flinger.protected_contents=true \
    ro.surface_flinger.set_idle_timer_ms=0 \
    ro.surface_flinger.set_touch_timer_ms=200 \
    ro.surface_flinger.use_color_management=true \
    ro.surface_flinger.use_content_detection_for_refresh_rate=false \
    ro.surface_flinger.wcg_composition_dataspace=143261696 \
    ro.vendor.display.array.auto.backlight=1286,1549,2178,3108,3954,4718,5034,5210,5478,5829,6306,6918,7402,7818,8378,8778,9470,10454,10878,11378,13062,14063,14268,14808,15417 \
    ro.vendor.display.array.auto.lux=0,2,3,5,10,18,30,60,150,250,400,600,800,970,1250,1500,1900,2460,3000,4100,6000,8000,20000,40000,60000 \
    ro.vendor.display.array.auto.nits=6,8,15,30,50,70,80,86,96,110,132,165,195,220,252,280,330,410,450,500,680,800,900,1200,1590 \
    ro.vendor.display.array.backlight=1286,1549,2178,3108,3954,4718,5034,5210,5478,5829,6306,6918,7402,7818,8378,8778,9470,10454,10878,11378,13062,14063 \
    ro.vendor.display.array.hbm.backlight=14063,14268,14808,15417 \
    ro.vendor.display.array.hbm.maxlux=8000,20000,40000,60000 \
    ro.vendor.display.array.hbm.minlux=7000,18000,38000,58000 \
    ro.vendor.display.array.lux=0,2,3,5,10,18,30,60,150,250,400,600,800,970,1250,1500,1900,2460,3000,4100,6000,8000 \
    ro.vendor.display.array.nits=6,8,15,30,50,70,80,86,96,110,132,165,195,220,252,280,330,410,450,500,680,800 \
    ro.vendor.display.game_mode.min.backlight=7480 \
    ro.vendor.display.hbm.maxbacklight=16383 \
    ro.vendor.display.low_brightness_threshold=0.344 \
    ro.vendor.display.normal.maxbacklight=14063 \
    ro.vendor.display.normal.minbacklight=45 \
    ro.vendor.display.panel.type=Flexible_AMOLED \
    ro.vendor.display.safe.backlight=11378 \
    ro.vendor.display.set_doze_fps_modeid=4 \
    ro.vendor.display.set_second_timer_ms=3000 \
    ro.vendor.display.thermal_limit_brightness=16383,14462,14036,13200,11378,10878,10332,9746,9086,8341,7480 \
    ro.vendor.display.user.control.lux=0,30,300,1000,2500,4500,8000 \
    vendor.display.comp_mask=0 \
    vendor.display.disable_3d_adaptive_tm=1 \
    vendor.display.disable_cwb_idle_fallback=1 \
    vendor.display.disable_dynamic_fps=1 \
    vendor.display.disable_excl_rect=0 \
    vendor.display.disable_excl_rect_partial_fb=1 \
    vendor.display.disable_hw_recovery_dump=1 \
    vendor.display.disable_offline_rotator=1 \
    vendor.display.disable_scaler=0 \
    vendor.display.disable_sdr_dimming=0 \
    vendor.display.disable_sdr_histogram=1 \
    vendor.display.disable_stc_dimming=1 \
    vendor.display.enable_async_powermode=0 \
    vendor.display.enable_async_vds_creation=1 \
    vendor.display.enable_display_extensions=1 \
    vendor.display.enable_dpps_dynamic_fps=1 \
    vendor.display.enable_early_wakeup=1 \
    vendor.display.enable_fp_unlock_Optimization=1 \
    vendor.display.enable_hdr10_gpu_target=1 \
    vendor.display.enable_ic_hw_roundedcorner=1 \
    vendor.display.enable_optimize_refresh=0 \
    vendor.display.enable_rounded_corner=0 \
    vendor.display.use_layer_ext=1 \
    vendor.display.use_smooth_motion=1 \
    vendor.display.vds_allow_hwc=1 \
    vendor.wv.oemcrypto.debug.enable_external_display_check=false
