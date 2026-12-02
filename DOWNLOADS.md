# Ryū KaeruOS™ Official Downloads (`FroggerPro`)

Official signed **Ryū KaeruOS™** builds for the **Nothing Phone (4a) Pro** (`A069P` /
`FroggerPro`) are hosted directly over HTTPS (with zero redirects) at **reapingonline.org**:

- **Downloads & verification guide:** https://reapingonline.org/downloads
- **Direct OTA feed (LineageOS 24 Updater):** https://ota.reapingonline.org/ryukaeruos/FroggerPro.json
- **Public signing certificate:** https://reapingonline.org/keys/ryukaeruos-releasekey.x509.pem

## Official Signing Identity

Every official `RELEASE` build is signed with the **ReapinOnline** release key:

```text
Subject:    C=US, ST=Nassau, L=Eastern View, O=ReapinOnline, OU=GreadReaper, CN=Reaps, emailAddress=reaper@reapingonline.org
SHA-256 FP: 72:E5:EA:5B:A5:B2:09:1A:0C:8C:DE:B4:16:2C:AC:41:EE:05:3A:EE:24:45:C0:34:75:A2:96:79:C3:45:8D:CE
```

Always verify downloads with `sha256sum -c SHA256SUMS` before flashing.
