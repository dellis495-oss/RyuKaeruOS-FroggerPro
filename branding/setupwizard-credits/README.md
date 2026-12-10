# Setup wizard credits logos

Drop-in resources for `packages/apps/SetupWizard/app/src/main/res/` (the Kaeru credits
screen, `KaeruCreditsActivity`). Each credit card shows its project's logo, tinted with the
card's accent colour (`@color/kaeru_credit_*`, brighter in `values-night`).

Apply: `cp -r branding/setupwizard-credits/res/. $ANDROID_BUILD_TOP/packages/apps/SetupWizard/app/src/main/res/`

| Logo | Source | Licence / note |
|---|---|---|
| Kali Linux, Alpine Linux, Parrot Security, LineageOS | [Simple Icons](https://github.com/simple-icons/simple-icons) | CC0 icon data |
| BlackArch | [BlackArch/blackarch-artwork](https://github.com/BlackArch/blackarch-artwork) `logo/ba-logo-transp.png`, reduced to a solid mask, ™ cropped | project artwork |
| Athena OS | char-white icon theme, `athena-symbolic.svg` | icon theme artwork |

All logos are trademarks of their respective projects and appear only to credit them.
`tools/make_logos.py source-logos <out>` regenerates the drawables; then run
`tools/expand_arcs.py` on each vector: Android cannot parse the compact arc flags
(`a1 1 0 011 1`) web SVGs use, and a bad path crashes the credits screen.
