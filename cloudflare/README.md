# MaestroTap Cloudflare migration

## Prepared content

- `maestrotap-site/` is a copy of the current public landing page and images.
- Until the custom download domain is connected, the Windows receiver button points to:
  `https://pub-7ebec4b8ab8e4600ba9be74fff44cab8.r2.dev/MaestroTap_Windows_v3.3.15.exe`
- Upload this local receiver file to R2 under that object name:
  `dist/MaestroTap_Receiver_v3.3.15_TEST.exe`
- Expected receiver SHA-256:
  `6CAF5750881A20F4D11835CF6BF9BD660E75D997B824E9915EC28CA27D2A5DF3`

## Cloudflare resources

1. Create a Standard-storage R2 bucket named `maestrotap-downloads`.
2. Upload the receiver as `MaestroTap_Windows_v3.3.15.exe` with content type
   `application/vnd.microsoft.portable-executable`.
3. Connect the R2 custom domain `downloads.maestrotap.com`.
4. Create a Pages project named `maestrotap` using direct upload and deploy the
   contents of `maestrotap-site/`.
5. Test the temporary `*.pages.dev` address and the R2 download before changing
   the live domain.
6. Add `maestrotap.com` and `www.maestrotap.com` as Pages custom domains.

## DNS safety

Before changing nameservers, preserve any records that are still needed. The
current domain has a Hetzner MX record and SPF record. Do not cancel Hetzner
hosting until the website, receiver download, and any required email service
have been migrated and verified.
