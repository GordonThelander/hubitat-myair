/**
 * MyAir Aircon
 *
 * Reads and controls an Advantage Air MyAir aircon through the MyAir wall tablet's local API (port 2025), with no
 * cloud and no login. One device for the aircon (on/off, mode, fan, set temperature) and one "MyAir Zone" child per
 * zone (open/close, how far open, and the zone's temperature where it has a sensor).
 *
 * Hub cost: one request of a few KB per check (default every minute) and one per command; an event only when a
 * value changes; nothing kept in state. While the tablet is not answering, one more request per check for each
 * other address listed, so a tablet that comes back at another address is found again.
 *
 * Copyright 2026 Gordon Thelander. Licensed under the Apache License, Version 2.0:
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Version: 1.2.0
 */
import groovy.transform.Field
import java.util.concurrent.ConcurrentHashMap

// The tablet handles one request at a time and answers 408 to a second, so commands queue here (merged, newest
// wins), go one at a time and retry while it is busy. Kept in memory, not in state, so nothing is written per poll.
@Field static final Map<Long, Map> PENDING = new ConcurrentHashMap<>()
@Field static final Map<Long, Boolean> BUSY = new ConcurrentHashMap<>()
@Field static final Map<Long, Integer> MISSES = new ConcurrentHashMap<>()

metadata {
    definition(name: "MyAir Aircon", namespace: "Hubitat Integrations", author: "Gordon Thelander",
               importUrl: "https://raw.githubusercontent.com/GordonThelander/hubitat-myair/main/drivers/myair-aircon.groovy") {
        capability "Actuator"
        capability "Sensor"
        capability "Switch"
        capability "Refresh"
        capability "ThermostatMode"
        capability "ThermostatFanMode"
        capability "ThermostatCoolingSetpoint"
        capability "ThermostatHeatingSetpoint"
        capability "ThermostatSetpoint"
        capability "ThermostatOperatingState"
        attribute "airconMode", "string"   // MyAir's own words: cool, heat, vent, dry, myauto
        attribute "fan", "string"
        attribute "online", "string"
        attribute "healthStatus", "enum", ["online", "offline"]
        command "setAirconMode", [[name: "mode", type: "ENUM", constraints: ["cool", "heat", "vent", "dry", "myauto"]]]
        command "setFan", [[name: "fan", type: "ENUM", constraints: ["low", "medium", "high", "auto"]]]
    }
    preferences {
        input "ip", "text", title: "MyAir wall tablet address", required: true
        input "otherIps", "text", title: "Other addresses the tablet may come back on (comma separated)", required: false
        input "aircon", "text", title: "Aircon id", defaultValue: "ac1"
        input "pollSeconds", "enum", title: "Check every", options: ["30": "30 seconds", "60": "1 minute", "300": "5 minutes"], defaultValue: "60"
        input "txtEnable", "bool", title: "Log changes", defaultValue: true
    }
}

void installed() { if (settings.ip) updated() }

/** Called by the MyAir Setup app: fills in the tablet's address and aircon id, then starts checking. */
void setup(String tabletIp, String acId) {
    device.updateSetting("ip", [type: "text", value: tabletIp])
    device.updateSetting("aircon", [type: "text", value: acId ?: "ac1"])
    device.updateDataValue("ip", tabletIp)
    updated()
}

void updated() {
    unschedule()
    BUSY.remove(device.idAsLong); PENDING.remove(device.idAsLong)
    sendEvent(name: "supportedThermostatModes", value: groovy.json.JsonOutput.toJson(["off", "cool", "heat", "fan", "dry", "auto"]))
    sendEvent(name: "supportedThermostatFanModes", value: groovy.json.JsonOutput.toJson(["low", "medium", "high", "auto"]))
    int s = (pollSeconds ?: "60") as int
    if (s < 60) schedule("0/${s} * * * * ?", "refresh") else if (s == 60) runEvery1Minute("refresh") else runEvery5Minutes("refresh")
    refresh()
}

private String acId() { aircon ?: "ac1" }

void refresh() {
    if (!ip || BUSY[device.idAsLong]) return
    asynchttpGet("gotData", [uri: "http://${ip}:2025", path: "/getSystemData", timeout: 10])
}

void gotData(resp, data) {
    def ac = resp.status == 200 ? body(resp)?.aircons?.get(acId()) : null
    Long id = device.idAsLong
    if (!ac) {
        // One missed check is usually the tablet busy with something else, so it is asked again 15 seconds later;
        // three misses in a row (under a minute) means the tablet has dropped off the network.
        int m = (MISSES[id] ?: 0) + 1; MISSES[id] = m
        if (m < 3) { runIn(15, "refresh"); return }
        if (device.currentValue("healthStatus") != "offline") log.warn "${device.displayName}: the MyAir tablet at ${ip} is not answering. It may need restarting."
        ev("online", "false"); ev("healthStatus", "offline")
        // A tablet that forgets its network settings when it restarts comes back on another address (its other MAC
        // has its own reservation in the router): ask each other address once per check until one answers.
        others().each { a -> asynchttpGet("gotOther", [uri: "http://${a}:2025", path: "/getSystemData", timeout: 10], [ip: a]) }
        return
    }
    if (device.currentValue("healthStatus") == "offline") log.info "${device.displayName}: the MyAir tablet is answering again."
    MISSES[id] = 0
    ev("online", "true"); ev("healthStatus", "online")
    def i = ac.info
    boolean on = i.state == "on"
    ev("switch", on ? "on" : "off")
    ev("airconMode", i.mode)
    ev("fan", i.fan == "autoAA" ? "auto" : i.fan)
    ev("thermostatFanMode", i.fan == "autoAA" ? "auto" : i.fan)
    ev("thermostatMode", on ? modeWord(i.mode) : "off")
    ev("thermostatOperatingState", !on ? "idle" : (i.mode == "cool" ? "cooling" : i.mode == "heat" ? "heating" : "fan only"))
    if (i.setTemp != null) {
        def t = i.setTemp as BigDecimal
        ev("thermostatSetpoint", t, "°C"); ev("coolingSetpoint", t, "°C"); ev("heatingSetpoint", t, "°C")
    }
    ac.zones?.each { k, z -> zoneEvents(k, z) }
}

private List<String> others() { (otherIps ?: "").tokenize(", ").collect { it.trim() }.findAll { it && it != ip } }

/** One of the other addresses answered: it becomes the address, and the old one joins the others to try. */
void gotOther(resp, data) {
    String found = data.ip
    if (found == ip || resp.status != 200 || !body(resp)?.aircons?.get(acId())) return
    String old = ip
    List<String> rest = (others() - found) + [old]
    device.updateSetting("ip", [type: "text", value: found])
    device.updateSetting("otherIps", [type: "text", value: rest.join(", ")])
    log.info "${device.displayName}: the MyAir tablet moved from ${old} to ${found}; using ${found} now."
    MISSES[device.idAsLong] = 0
    gotData(resp, null)
}

/** The tablet does not always say its reply is JSON, so read the text ourselves. */
private body(resp) { try { new groovy.json.JsonSlurper().parseText(resp.data as String) } catch (e) { null } }

private String modeWord(m) { m == "vent" ? "fan" : m == "myauto" ? "auto" : m }

private void ev(String n, v, String unit = null) {
    if (device.currentValue(n)?.toString() == v?.toString()) return
    if (txtEnable) log.info "${device.displayName} ${n} is ${v}"
    sendEvent(name: n, value: v, unit: unit)
}

private void zoneEvents(String key, z) {
    String dni = "${device.deviceNetworkId}-${key}"
    def ch = getChildDevice(dni)
    if (!ch) {
        ch = addChildDevice("Hubitat Integrations", "MyAir Zone", dni, [name: "MyAir Zone", label: "${z.name} Zone", isComponent: false])
    }
    ch.applyZone(z)
}

/* ---- Commands ---- */

void on() { send([info: [state: "on"]]) }
void off() { send([info: [state: "off"]]) }

void setThermostatMode(String m) {
    if (m == "off") { off(); return }
    String my = m == "fan" ? "vent" : m == "auto" ? "myauto" : m
    send([info: [state: "on", mode: my]])
}
void setAirconMode(String m) { send([info: [mode: m]]) }
void cool() { setThermostatMode("cool") }
void heat() { setThermostatMode("heat") }
void auto() { setThermostatMode("auto") }
void emergencyHeat() { setThermostatMode("heat") }
void setThermostatFanMode(String f) { send([info: [fan: f]]) }
void setFan(String f) { send([info: [fan: f]]) }
void fanAuto() { setFan("auto") }
// A thermostat's Fan On means "run the fan": with the aircon off it starts in vent (fan only) mode; when it is already
// running (cooling, heating) the fan is already going, so nothing changes.
void fanOn() { if (device.currentValue("switch") != "on") send([info: [state: "on", mode: "vent"]]) }
void fanCirculate() { if (device.currentValue("switch") != "on") send([info: [state: "on", mode: "vent", fan: "low"]]) else setFan("low") }
void setCoolingSetpoint(t) { setTemp(t) }
void setHeatingSetpoint(t) { setTemp(t) }
void setThermostatSetpoint(t) { setTemp(t) }
private void setTemp(t) { send([info: [setTemp: Math.round((t as BigDecimal) as double) as int]]) }
void setSupportedThermostatModes(modes) {}
void setSupportedThermostatFanModes(modes) {}

// MyAir Zone children call this with what to change, e.g. [state: "open", value: 60] or [setTemp: 22].
void zoneCommand(cd, Map z) { send([zones: [(cd.deviceNetworkId.tokenize("-").last()): z]]) }

private void send(Map change) {
    if (!ip) { log.warn "${device.displayName}: no MyAir address set"; return }
    Long id = device.idAsLong
    PENDING[id] = merge(PENDING[id] ?: [:], change)
    if (!BUSY[id]) flush()
}

/** Older under newer: a value in newer replaces the same value in older. */
private Map merge(Map older, Map newer) {
    Map out = new LinkedHashMap(older)
    newer.each { k, v -> out[k] = (v instanceof Map && out[k] instanceof Map) ? merge(out[k] as Map, v as Map) : v }
    out
}

void flush(Map data = null) {
    Long id = device.idAsLong
    Map body = PENDING.remove(id)
    if (!body) { BUSY.remove(id); return }
    BUSY[id] = true
    int attempt = (data?.attempt ?: 0) as int
    String json = groovy.json.JsonOutput.toJson([(acId()): body])
    asynchttpGet("sent", [uri: "http://${ip}:2025", path: "/setAircon", query: [json: json], timeout: 10], [body: body, attempt: attempt])
}

void sent(resp, data) {
    Long id = device.idAsLong
    boolean ok = resp.status == 200 && body(resp)?.ack
    if (!ok) {
        int attempt = (data.attempt as int) + 1
        if (attempt < 5) {
            // Put it back under anything newer, and try again shortly.
            PENDING[id] = merge(data.body as Map, PENDING[id] ?: [:])
            runInMillis(1500, "flush", [data: [attempt: attempt]])
            return
        }
        log.warn "${device.displayName}: MyAir did not accept ${groovy.json.JsonOutput.toJson(data.body)} (${resp.status})"
    }
    if (PENDING[id]) { runInMillis(300, "flush"); return }
    BUSY.remove(id)
    runIn(2, "refresh")
}
