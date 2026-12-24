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
2. **Apps > Add user app > MyAir Setup**, press **Find MyAir**. It asks every address on the hub's network once
   (under a minute) and lists each aircon it finds, by your MyAir system's name.
3. Press **Done**. A **MyAir Aircon** device is added with the tablet's address filled in, and its zones appear
   within a minute.

If the search finds nothing, enter the tablet's address in the app instead. The MyAir app shows it under
Setup > Advanced Info (TSP IP). Giving the tablet a fixed address in your router keeps it from moving.

Some tablets forget their Wi-Fi settings when they restart and come back with a different MAC, and so a different
address. Reserve an address in your router for each MAC the tablet uses, and list the others in the aircon device's
**Other addresses** setting. When the tablet stops answering, the driver asks those addresses once a check and moves
to whichever answers. It accepts an address only if the reply holds an aircon with the device's Aircon id, so with more than one MyAir
system on the network give each its own list.

## Notes

- The driver checks MyAir every minute by default (30 seconds or 5 minutes can be chosen). Each check is one small
  request; an event is sent only when something changes.
- The MyAir tablet answers one request at a time. Commands sent close together are merged and queued, and retried
  when the tablet is busy, so a rule can change mode, fan and temperature in one go.
- **Offline:** when the tablet stops answering (three missed checks, under a minute), `healthStatus` becomes
  `offline`, `online` becomes `false`, and a warning is logged. A rule on `healthStatus` can tell you the tablet
  needs restarting. Both go back to online by themselves when it answers again.
- A system with more than one aircon: the setup app adds one device for each.
- Fan On (thermostat command) with the aircon off starts it in fan-only (vent) mode.

Licensed under the Apache License 2.0.
