<div align="center">

<img src="../docs/assets/readme/creamy-divider.svg" alt="" width="100%" />

# ◈ J.A.R.V.I.S. Windows Companion Agent

*Child-node Unified Device Network (UDN) agent for Windows with DPAPI secret protection.*

<img src="../docs/assets/readme/creamy-divider.svg" alt="" width="100%" />

</div>

<br/>

Joins the **JARVIS Device Network** as a **child** device.
- **Status:** Implemented (**not yet run on a physical Windows PC**). Crypto and protocol signatures are unit-tested (`python -m unittest discover -s tests`) and verified against server-side signature validation.

## Setup

1. Install Python dependencies:
   ```bash
   pip install -r requirements.txt
   ```
2. Launch and sign in with your JARVIS account:
   ```bash
   python jarvis_udn_agent.py --url https://<ref>.supabase.co --key <publishable key>
   ```
   *(Only the publishable key is used; `service_role` is never needed. The PC remains uncontrollable until approved by a parent in **Device Network**.)*

## Capabilities & Security Boundaries

- **Supported Commands:** `device.info`, `device.battery`, `device.connectivity`, `device.lock`, `app.launch` (allow-list only), `notify.show`.
- **Consent Gate:** Sensitive (consent-required) commands are rejected because this agent cannot display an on-device approval prompt.
- **Secret Storage:** Device private keys and refresh tokens are sealed using **Windows DPAPI**; the agent refuses to run outside Windows.

<br/>

<img src="../docs/assets/readme/footer-wave.svg" alt="JARVIS Windows Companion Agent" width="100%" />
