<div align="center">

<img src="../docs/assets/readme/creamy-divider.svg" alt="" width="100%" />

# ⬡ J.A.R.V.I.S. Home Hub

*Encrypted outbound HTTPS gateway for controlling LAN and BLE smart-home devices remotely.*

<img src="../docs/assets/readme/creamy-divider.svg" alt="" width="100%" />

</div>

<br/>

Gateway for controlling devices on your home network when your phone is away. **Outbound HTTPS only** — nothing listens on an exposed port.

## Setup & Usage

1. Apply [`supabase/migrations/20261117000000_jarvis_home.sql`](../supabase/migrations/20261117000000_jarvis_home.sql) to the `JARVIS-CLOUD_CLI` project.
2. Install dependencies (`Python 3.10+`; Windows 11 first):
   ```bash
   pip install -r requirements.txt
   ```
3. Copy [`config.example.json`](config.example.json) to `%APPDATA%\JarvisHomeHub\config.json` and paste the **publishable** key (never a `service_role` key).
4. Authenticate and launch:
   ```bash
   python jarvis_home_hub.py login
   python jarvis_home_hub.py run
   ```
5. Optional LAN device credential:
   ```bash
   python jarvis_home_hub.py set-device-password <device_id>
   ```
   *(Stored securely in the OS credential vault.)*
6. In the Android app: **Home Settings → Home Hub Configuration → Check Home Hubs**, then enable *"Use Home Hub if the phone can't reach it"* per device.

## Supported Protocols & Verification

- **Devices:** Tasmota, Shelly Gen1, custom HTTP URLs, and BLE writes (optional `bleak`).
- **Autostart (Windows):** Create a Task Scheduler task executing `python jarvis_home_hub.py run`.
- **Unit Tests:** `python -m unittest test_hub`

<br/>

<img src="../docs/assets/readme/footer-wave.svg" alt="JARVIS Home Hub" width="100%" />
