# External USB Wi-Fi & Bluetooth firmware (`configs/wifi-firmware/`)

Uncompressed firmware blobs copied from Arch/Athena OS `linux-firmware`
(`/usr/lib/firmware`, upstream https://git.kernel.org/pub/scm/linux/kernel/git/firmware/linux-firmware.git)
and installed into `/vendor/firmware` for the external USB adapter kernel modules built by
`FroggerPro.config`:

- `ath9k_htc/`: Qualcomm Atheros AR9271 / AR7010 (`ath9k_htc.ko`)
- `carl9170-1.fw`: Atheros AR9170 (`carl9170.ko`)
- `mt7601u.bin`, `mt7662*.bin`, `mediatek/mt7610u.bin`, `mediatek/mt7662u*.bin`: MediaTek MT7601U / MT76x0U / MT76x2U
- `mediatek/WIFI_*MT7961*1a*`: MediaTek MT7921U rev-1a fallback (base MT7921/MT7961 Wi-Fi + BT + `rt2870.bin` + `rtw8822c` + `rtl8761bu_config` + `rtl8822cu` + `r8152` come from AOSP `external/linux-firmware` modules in `PRODUCT_PACKAGES`)
- `rt73.bin`: Ralink RT2501 / RT73 (`rt73usb.ko`)
- `mediatek/mt7663*.bin`: MediaTek MT7663U (`mt7663u.ko`)
- `rtw88/`: Realtek RTL8822BU / RTL8821CU / RTL8723DU (`rtw88_*.ko`)
- `rtlwifi/`: Realtek RTL8xxxU (`rtl8xxxu.ko`)
- `rtl_bt/`: Realtek USB Bluetooth dongles (`btusb.ko`)

Redistribution follows each blob's license in upstream `linux-firmware` (`WHENCE` / `LICENCE.*`).
