# Code signing

Windows **Smart App Control** blocks unsigned apps outright, and SmartScreen and many antivirus products warn about them. Signing fixes this. The build workflow already has the signing steps. They stay switched off until the settings below exist.

## Why both FFmpeg and srt.dll get signed
The Windows downloads are single `SRT Streamer.exe` files. Each one unpacks `ffmpeg.exe` (and, in the with-srt-stats build, `srt.dll`) to a temporary folder when it starts, and Windows checks those files again when they run. So the build signs in two stages:
1. the bundled `ffmpeg.exe` and `srt.dll`, **before** they're packed into the exe,
2. the finished `SRT Streamer.exe` files, **after** packing.

It then verifies every signature and self-tests the signed exes. Microsoft's Visual C++ runtime DLLs bundled with `srt.dll` are already signed by Microsoft, so they're left alone. The signing commands live in [`sign.ps1`](sign.ps1).

## Choosing a signing service

| | Microsoft Trusted Signing | SignPath Foundation | Traditional certificate (for example Certum Open Source) |
|---|---|---|---|
| Cost | about $10/month (Basic) | free for open source | about €30–70/year |
| Who can get it | individuals in the US and Canada; organizations with a verifiable business history | open-source projects, after review | individuals and organizations worldwide |
| Publisher shown | **your verified name** | "SignPath Foundation" | your name |
| Time to start | hours to a few days (ID check) | application review, possibly weeks | days; key on a smart card or cloud service |
| Signing in GitHub Actions | fully automatic (already set up here) | automatic; you approve each release in SignPath | awkward: usually needs a person present |
| Signs the bundled FFmpeg | yes | ask SignPath (FFmpeg isn't built from this project's code) | yes |

Recommended: **Microsoft Trusted Signing** if you're eligible. Otherwise apply to **SignPath**.

Prices, eligibility and names change (Microsoft has been renaming Trusted Signing to Artifact Signing), so check the providers' current terms. The portal wording may differ slightly from the steps below.

---

## Option A: Microsoft Trusted Signing

### 1. Azure: the signing account (about $10 a month, Basic tier)
1. Sign in at https://portal.azure.com with a Microsoft account and create a **pay-as-you-go subscription** if you don't have one.
2. **Subscriptions** → your subscription → **Resource providers** → register **Microsoft.CodeSigning**.
3. Create a **Trusted Signing account**: pick a resource group, a name (for example `srtstreamer`), a region and the **Basic** SKU. Note the account's **endpoint** (for example `https://eus.codesigning.azure.net/` for East US).
4. On that account, give yourself the **Trusted Signing Identity Verifier** role (Access control (IAM) → Add role assignment).
5. **Identity validation** → **New identity** → **Public** → **Individual** (or Organization, if you sign as a company). You'll verify with a government ID. Approval can take from a few hours to several days.
6. When validation succeeds: **Certificate profiles** → **Create** → **Public Trust**, linked to that identity. Note the **profile name**.

### 2. Azure: a sign-in for GitHub Actions
1. **Microsoft Entra ID** → **App registrations** → **New registration** (for example `srt-streamer-ci`). Note the **Application (client) ID** and **Directory (tenant) ID**.
2. In that app registration: **Certificates & secrets** → **New client secret**. Copy the secret's **value**.
3. Back on the Trusted Signing account: **Access control (IAM)** → **Add role assignment** → **Trusted Signing Certificate Profile Signer** → assign it to the app registration.

### 3. GitHub: tell the workflow
In the repository: **Settings** → **Secrets and variables** → **Actions**.

| Kind | Name | Value |
|---|---|---|
| Secret | `AZURE_TENANT_ID` | Directory (tenant) ID |
| Secret | `AZURE_CLIENT_ID` | Application (client) ID |
| Secret | `AZURE_CLIENT_SECRET` | the client secret's value |
| Variable | `TRUSTED_SIGNING_ENDPOINT` | the account endpoint, for example `https://eus.codesigning.azure.net/` |
| Variable | `TRUSTED_SIGNING_ACCOUNT` | the signing account name |
| Variable | `TRUSTED_SIGNING_PROFILE` | the certificate profile name |

The next build signs everything automatically, and release zips are signed from then on.

---

## Option B: SignPath Foundation (free for open source)
The certificate is issued to SignPath Foundation, so Windows shows **"SignPath Foundation"** as the publisher. Smart App Control still accepts it.

### What SignPath usually expects
Confirm these on signpath.org, since their terms may change:
- An approved open-source license (this repository is GPL-2.0), a public repository and active maintenance.
- At least one published release.
- A **code signing policy** on the project page, typically:
  - the line "Free code signing provided by SignPath.io, certificate by SignPath Foundation",
  - who writes, reviews and approves releases,
  - a privacy statement: the app sends the stream only to the SRT destination you enter, and the optional "Internet test" contacts Cloudflare. Nothing else is sent.
- Two-factor sign-in on GitHub and SignPath.
- Builds made by GitHub Actions from the public source (already the case), and a manual approval of each release in SignPath.

### Steps
1. Apply on signpath.org with the repository URL, license and a description. Ask whether they'll sign the bundled FFmpeg. `srt.dll` is built from SRT's source in this workflow.
2. After approval, install SignPath's GitHub App on the repository.
3. From your SignPath project, note the **organization ID**, **project slug**, **signing policy slug** and **artifact configuration slug**. Add a SignPath API token as the repository secret `SIGNPATH_API_TOKEN`.
4. The workflow's two signing steps then need switching from Microsoft to SignPath. That's a small change to the workflow (not done yet).

---

## Not recommended: self-signing
A self-signed certificate is free, but Windows only trusts it on PCs where you install it as a trusted root yourself. It does nothing for Smart App Control, SmartScreen or antivirus reputation, and it never helps on anyone else's PC.
