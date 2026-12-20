/**
 * MyAir Setup
 *
 * Finds Advantage Air MyAir wall tablets on the local network and adds a "MyAir Aircon" device for each aircon,
 * with its address already filled in. The zones then appear on their own.
 *
 * Hub cost: nothing while idle. "Find MyAir" asks each address on the hub's own network once (port 2025, ten at a
 * time, two-second limit each) and stops.
 *
 * Copyright 2026 Gordon Thelander. Licensed under the Apache License, Version 2.0:
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Version: 1.1.0
 */
import groovy.transform.Field
import java.util.concurrent.ConcurrentHashMap

definition(
    name: "MyAir Setup",
    namespace: "Hubitat Integrations",
    author: "Gordon Thelander",
    description: "Finds your Advantage Air MyAir system and adds its aircon and zones to Hubitat.",
    category: "Convenience",
    iconUrl: "",
    iconX2Url: "",
    singleInstance: true,
    importUrl: "https://raw.githubusercontent.com/GordonThelander/hubitat-myair/main/apps/myair-setup.groovy"
)

preferences {
    page(name: "mainPage")
}

// A search in progress: what has answered so far and how many addresses are still to ask. In memory only; a search
// lasts under a minute and nothing about it needs to survive a restart.
@Field static final Map<Long, Map> FOUND = new ConcurrentHashMap<>()
@Field static final Map<Long, List> TO_ASK = new ConcurrentHashMap<>()
@Field static final Map<Long, Integer> WAITING = new ConcurrentHashMap<>()
@Field static final int AT_ONCE = 10

def mainPage() {
    boolean searching = (WAITING[app.id] ?: 0) > 0 || TO_ASK[app.id]
    Map found = FOUND[app.id] ?: [:]
    dynamicPage(name: "mainPage", title: "MyAir Setup", install: true, uninstall: true, refreshInterval: searching ? 3 : 0) {
        section {
            paragraph "Adds your Advantage Air MyAir aircon to Hubitat. The MyAir wall tablet must be on and on the same network as the hub."
        }
        List mine = getChildDevices()
        if (mine) {
            section("Added") {
                mine.each { d -> paragraph "${d.displayName}: ${d.currentValue('switch') ?: 'waiting for its first reading'}, tablet at ${d.getDataValue('ip')}" }
            }
        }
        section("Find your MyAir") {
            if (searching) {
                int left = (TO_ASK[app.id]?.size() ?: 0) + (WAITING[app.id] ?: 0)
                paragraph "Searching the network… ${left} addresses left to ask."
            } else {
                input "find", "button", title: found ? "Search again" : "Find MyAir"
                if (state.searched && !found && !mine) paragraph "No MyAir tablet answered. Check it is on and on the same network, or enter its address below."
            }
        }
        if (found) {
            section("Found") {
                found.each { String ip, Map sys ->
                    sys.aircons.each { String ac, String name ->
                        String dni = dniFor(ip, ac)
                        if (getChildDevice(dni)) paragraph "${sys.name}: ${name} is added."
                        else input "add_${ip.replace('.', '_')}_${ac}", "bool", title: "Add ${sys.name}: ${name}", defaultValue: true, submitOnChange: false
                    }
                }
                paragraph "Press Done to add the ones that are switched on."
            }
        }
        section("Or enter the tablet's address") {
            input "manualIp", "text", title: "MyAir wall tablet address, for example 192.168.1.50", required: false, submitOnChange: true
            if (settings.manualIp) {
                input "checkManual", "button", title: "Check this address"
            }
        }
    }
}

void appButtonHandler(String btn) {
    if (btn == "find") startSearch()
    if (btn == "checkManual" && settings.manualIp) {
        FOUND[app.id] = FOUND[app.id] ?: new ConcurrentHashMap()
        WAITING[app.id] = 1
        ask(settings.manualIp.trim())
    }
}

private void startSearch() {
    String hubIp = location.hubs[0]?.localIP ?: location.hub?.localIP
    if (!hubIp) { log.warn "MyAir Setup: the hub's own address is not known"; return }
    String net = hubIp.substring(0, hubIp.lastIndexOf('.') + 1)
    FOUND[app.id] = new ConcurrentHashMap()
    TO_ASK[app.id] = Collections.synchronizedList((1..254).collect { "${net}${it}" as String } - hubIp)
    WAITING[app.id] = 0
    state.searched = true
    askMore()
}

/** Keeps AT_ONCE questions out at a time until every address has been asked. */
private void askMore() {
    List left = TO_ASK[app.id]
    while (left && (WAITING[app.id] ?: 0) < AT_ONCE) {
        String ip = left.remove(0)
        WAITING[app.id] = (WAITING[app.id] ?: 0) + 1
        ask(ip)
    }
}

private void ask(String ip) {
    asynchttpGet("answered", [uri: "http://${ip}:2025", path: "/getSystemData", timeout: 2], [ip: ip])
}

void answered(resp, data) {
    WAITING[app.id] = Math.max(0, (WAITING[app.id] ?: 1) - 1)
    try {
        if (resp.status == 200) {
            def j = new groovy.json.JsonSlurper().parseText(resp.data as String)
            if (j?.aircons) {
                Map acs = [:]
                j.aircons.each { k, v -> acs[k as String] = (v?.info?.name ?: k) as String }
                FOUND[app.id][data.ip] = [name: (j.system?.name ?: "MyAir") as String, aircons: acs]
                log.info "MyAir Setup: found ${j.system?.name} at ${data.ip}"
            }
        }
    } catch (e) { /* not a MyAir tablet */ }
    askMore()
}

private String dniFor(String ip, String ac) { "myair-${ip.replace('.', '_')}-${ac}" }

def installed() { addChosen() }
def updated() { addChosen() }

private void addChosen() {
    state.searched = false
    (FOUND[app.id] ?: [:]).each { String ip, Map sys ->
        sys.aircons.each { String ac, String name ->
            String dni = dniFor(ip, ac)
            if (getChildDevice(dni) || settings["add_${ip.replace('.', '_')}_${ac}"] == false) return
            String label = sys.aircons.size() > 1 ? "MyAir ${name}" : "MyAir Aircon"
            def d = addChildDevice("Hubitat Integrations", "MyAir Aircon", dni, [name: "MyAir Aircon", label: label, isComponent: false])
            d.setup(ip, ac)
            log.info "MyAir Setup: added ${label} (${ip}, ${ac})"
        }
    }
}

def uninstalled() {
    getChildDevices().each { deleteChildDevice(it.deviceNetworkId) }
}
