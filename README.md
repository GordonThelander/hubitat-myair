# MyAir Aircon for Hubitat

Controls an Advantage Air **MyAir** aircon from Hubitat over your own network, through the local API on the MyAir
wall tablet. No cloud account, no login.

- **MyAir Aircon** device: on/off, mode (cool, heat, vent, dry, MyAuto), fan, set temperature. It also works as a
  thermostat for dashboards, rules and voice assistants.
- **MyAir Zone** devices, one per zone, made automatically: On opens the zone, Off closes it, and the level is how
  far it is open. A zone with a sensor also shows its temperature and takes a target temperature.

## Install

1. In Hubitat Package Manager choose **Install**, then **From a URL**, and enter
   `https://raw.githubusercontent.com/GordonThelander/hubitat-myair/main/packageManifest.json`.
2. Find the wall tablet's address: it is the MyAir tablet's IP on your network (your router lists it). The API is on
   port 2025; `http://<address>:2025/getSystemData` in a browser shows the system's data.
   Giving the tablet a fixed address in your router keeps it from moving.
3. **Devices > Add device > Virtual**, choose type **MyAir Aircon**, save, enter the tablet's address in its
   preferences and save again. The zones appear within a minute.

## Notes

- The driver checks MyAir every minute by default (30 seconds or 5 minutes can be chosen). Each check is one small
  request; an event is sent only when something changes.
- A system with more than one aircon: add one MyAir Aircon device for each and set its **Aircon id** (`ac1`, `ac2`).
- The MyAir tablet must stay on and on your network; when it cannot be reached the device's `online` reads `false`.

Licensed under the Apache License 2.0.
