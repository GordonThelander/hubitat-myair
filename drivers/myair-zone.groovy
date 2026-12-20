/**
 * MyAir Zone
 *
 * One zone of an Advantage Air MyAir aircon, made and kept up to date by the "MyAir Aircon" driver. On opens the
 * zone, Off closes it, and the level is how far it is open (MyAir moves in steps of 5%, from 5% to 100%). A zone
 * with a temperature sensor also reports its temperature and takes a target temperature.
 *
 * Copyright 2026 Gordon Thelander. Licensed under the Apache License, Version 2.0:
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Version: 1.0.0
 */
metadata {
    definition(name: "MyAir Zone", namespace: "Hubitat Integrations", author: "Gordon Thelander",
               importUrl: "https://raw.githubusercontent.com/GordonThelander/hubitat-myair/main/drivers/myair-zone.groovy") {
        capability "Actuator"
        capability "Sensor"
        capability "Switch"
        capability "SwitchLevel"
        capability "TemperatureMeasurement"
        capability "Refresh"
        attribute "targetTemperature", "number"
        command "open"
        command "close"
        command "setTargetTemperature", [[name: "temperature*", type: "NUMBER", description: "°C, for a zone with a sensor"]]
    }
    preferences {
        input "txtEnable", "bool", title: "Log changes", defaultValue: true
    }
}

/** Called by the MyAir Aircon parent with the zone as MyAir reports it. */
void applyZone(Map z) {
    ev("switch", z.state == "open" ? "on" : "off")
    if (z.value != null) ev("level", z.value as int, "%")
    // MyAir reports 0 for a zone without a sensor; only a zone with one has a temperature.
    int sensor = (z.type ?: 0) as int
    if (sensor > 0 && z.measuredTemp) {
        ev("temperature", z.measuredTemp as BigDecimal, "°C")
        if (z.setTemp != null) ev("targetTemperature", z.setTemp as BigDecimal, "°C")
    }
}

private void ev(String n, v, String unit = null) {
    if (device.currentValue(n)?.toString() == v?.toString()) return
    if (txtEnable) log.info "${device.displayName} ${n} is ${v}"
    sendEvent(name: n, value: v, unit: unit)
}

void on() { open() }
void off() { close() }
void open() { parent?.zoneCommand(device, [state: "open"]) }
void close() { parent?.zoneCommand(device, [state: "close"]) }

void setLevel(level, duration = null) {
    int l = level as int
    if (l <= 0) { close(); return }
    int v = Math.max(5, Math.min(100, (l + 2).intdiv(5) * 5))
    parent?.zoneCommand(device, [state: "open", value: v])
}

void setTargetTemperature(t) {
    parent?.zoneCommand(device, [setTemp: Math.max(16, Math.min(32, Math.round((t as BigDecimal) as double) as int))])
}

void refresh() { parent?.refresh() }
