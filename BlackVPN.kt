/*
 * BlackVPN.kt — всё в одном файле (UI + мост + VpnService).
 * Положи в app/src/main/java/com/blackvpn/BlackVpn.kt
 * Единственное, что нельзя вынести в .kt — манифест (Android так устроен), вставь это в AndroidManifest.xml:
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
  <uses-permission android:name="android.permission.INTERNET"/>
  <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE"/>
  <uses-permission android:name="android.permission.FOREGROUND_SERVICE"/>
  <uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE"/>
  <uses-permission android:name="android.permission.POST_NOTIFICATIONS"/>
  <application android:label="black VPN" android:icon="@mipmap/ic_launcher" android:theme="@android:style/Theme.Black.NoTitleBar">
    <activity android:name=".MainActivity" android:exported="true">
      <intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/></intent-filter>
    </activity>
    <service android:name=".BlackVpnService" android:exported="false"
        android:permission="android.permission.BIND_VPN_SERVICE"
        android:foregroundServiceType="specialUse">
      <intent-filter><action android:name="android.net.VpnService"/></intent-filter>
      <property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="vpn"/>
    </service>
  </application>
</manifest>

 * build.gradle: minSdk 26, namespace com.blackvpn, + libbox.aar в app/libs (sing-box ядро).
 */
package com.blackvpn

import android.app.*
import android.app.Activity
import android.content.Intent
import android.net.*
import android.net.VpnService
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.webkit.*
import java.net.InetSocketAddress
import java.net.Socket
import org.json.JSONObject

val HTML = """<!DOCTYPE html>
<html lang="ru"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<title>black VPN</title>
<style>
:root{--bg:#000;--card:#0e0e10;--line:#1c1c20;--tx:#f2f2f4;--dim:#7d7d86;--ac:#fff;--ok:#3ddc84;--warn:#ffb020}
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
body{margin:0;background:var(--bg);color:var(--tx);font-family:system-ui,sans-serif;padding:env(safe-area-inset-top) 0 env(safe-area-inset-bottom)}
header{display:flex;justify-content:space-between;align-items:center;padding:18px 20px 6px}
h1{font-size:20px;margin:0;letter-spacing:.5px}
.tabs{display:flex;gap:8px;padding:10px 20px}
.tab{flex:1;text-align:center;padding:10px;border-radius:12px;background:var(--card);border:1px solid var(--line);color:var(--dim);font-size:14px}
.tab.on{color:#000;background:var(--ac)}
.hero{display:flex;flex-direction:column;align-items:center;padding:22px 0 12px}
.btn{width:150px;height:150px;border-radius:50%;border:2px solid var(--line);background:radial-gradient(circle at 50% 35%,#18181b,#050505);color:var(--tx);font-size:16px;transition:.4s;position:relative}
.btn.on{border-color:var(--ok);box-shadow:0 0 40px #3ddc8444}
.btn.busy{border-color:var(--warn);animation:p 1s infinite}
@keyframes p{50%{box-shadow:0 0 36px #ffb02055}}
.st{margin-top:14px;color:var(--dim);font-size:14px}
.cur{margin:6px 20px;padding:12px 16px;background:var(--card);border:1px solid var(--line);border-radius:14px;display:flex;justify-content:space-between;font-size:14px}
.list{padding:6px 20px 30px}
.sv{display:flex;align-items:center;justify-content:space-between;background:var(--card);border:1px solid var(--line);border-radius:14px;padding:13px 16px;margin-top:8px}
.sv.sel{border-color:var(--ac)}
.sv b{font-size:15px}.sv small{display:block;color:var(--dim);margin-top:3px}
.ms{font-weight:600}.g{color:var(--ok)}.y{color:var(--warn)}
.tag{font-size:10px;border:1px solid var(--line);border-radius:6px;padding:2px 6px;margin-left:6px;color:var(--dim)}
</style></head><body>
<header><h1>black VPN</h1><span class="tag" id="net">—</span></header>
<div class="tabs"><div class="tab on" data-g="wifi">WiFi · 15</div><div class="tab" data-g="lte">LTE обход · 5</div></div>
<div class="hero"><button class="btn" id="pw">Подключить</button><div class="st" id="st">отключено</div></div>
<div class="cur"><span id="cn">Выбери сервер</span><span class="ms" id="cp">—</span></div>
<div class="list" id="ls"></div>
<script>
// ===== SERVERS: 20 шт. host/port/uuid/sni — FILL реальными значениями со своих VPS =====
const mk=(id,name,loc,g,host)=>({id,name,loc,g,host,port:443,uuid:"FILL-UUID",sni:"FILL-SNI",pbk:"FILL-REALITY-PUBKEY",sid:"FILL-SHORTID"});
const S=[
 ...["Frankfurt","Amsterdam","Helsinki","Warsaw","Stockholm"].map((c,i)=>mk("l"+i,c+" LTE",c,"lte","lte"+i+".FILL.com")),
 ...["Frankfurt","Amsterdam","Helsinki","Warsaw","Stockholm","Paris","London","Vienna","Prague","Riga","Vilnius","Tallinn","Milan","Madrid","Zurich"].map((c,i)=>mk("w"+i,c,c,"wifi","w"+i+".FILL.com"))
];
let grp="wifi",sel=null,on=false,ping={};
const ${'$'}=id=>document.getElementById(id);
const A=window.Android;
function cls(p){return p<60?"g":p<100?"y":""}
function render(){
 ${'$'}("ls").innerHTML=S.filter(s=>s.g==grp).sort((a,b)=>(ping[a.id]??999)-(ping[b.id]??999)).map(s=>{
  const p=ping[s.id];return `<div class="sv ${'$'}{sel&&sel.id==s.id?'sel':''}" data-id="${'$'}{s.id}"><div><b>${'$'}{s.name}</b><span class="tag">${'$'}{s.g.toUpperCase()}</span><small>${'$'}{s.host}</small></div><span class="ms ${'$'}{p?cls(p):''}">${'$'}{p?p+" мс":"…"}</span></div>`}).join("");
 document.querySelectorAll(".sv").forEach(e=>e.onclick=()=>{sel=S.find(s=>s.id==e.dataset.id);${'$'}("cn").textContent=sel.name;${'$'}("cp").textContent=(ping[sel.id]||"—")+" мс";render()});
}
document.querySelectorAll(".tab").forEach(t=>t.onclick=()=>{document.querySelectorAll(".tab").forEach(x=>x.classList.remove("on"));t.classList.add("on");grp=t.dataset.g;render()});
async function measure(){
 for(const s of S){ // реальный TCP-пинг через нативный мост; без моста — fetch-замер
  try{ ping[s.id]= A? A.ping(s.host,s.port) : await new Promise(r=>{const t=performance.now();fetch("https://"+s.host,{mode:"no-cors",cache:"no-store"}).finally(()=>r(Math.round(performance.now()-t)))}) }catch(e){ping[s.id]=999}
  render();
 }
 // авто-выбор самого быстрого (<100 мс) в текущей группе
 const best=S.filter(s=>s.g==grp&&ping[s.id]<100).sort((a,b)=>ping[a.id]-ping[b.id])[0];
 if(best&&!sel){sel=best;${'$'}("cn").textContent=best.name;${'$'}("cp").textContent=ping[best.id]+" мс";render()}
}
${'$'}("pw").onclick=()=>{
 if(!sel){${'$'}("st").textContent="выбери сервер";return}
 if(on){A&&A.disconnect();setState(false);return}
 ${'$'}("pw").className="btn busy";${'$'}("st").textContent="подключение…";
 if(A)A.connect(JSON.stringify(sel)); else setTimeout(()=>setState(true),900);
};
window.onVpnState=v=>setState(v); // зовётся из Kotlin
function setState(v){on=v;${'$'}("pw").className="btn"+(v?" on":"");${'$'}("pw").textContent=v?"Отключить":"Подключить";${'$'}("st").textContent=v?"защищено · "+sel.name:"отключено"}
window.onNet=n=>${'$'}("net").textContent=n; // "LTE" | "WiFi"
render();measure();
</script></body></html>
"""



class MainActivity : Activity() {
    lateinit var web: WebView
    private var pending: String? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            setBackgroundColor(0xFF000000.toInt())
            addJavascriptInterface(Bridge(), "Android")
            loadDataWithBaseURL("https://blackvpn.local/", HTML, "text/html", "utf-8", null)
        }
        setContentView(web)
        BlackVpnService.onState = { on -> runOnUiThread { web.evaluateJavascript("onVpnState($on)", null) } }
        // тип сети (LTE/WiFi) в шапку
        val cm = getSystemService(ConnectivityManager::class.java)
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) {
                val t = if (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) "WiFi" else "LTE"
                runOnUiThread { web.evaluateJavascript("onNet('$t')", null) }
            }
        })
    }

    inner class Bridge {
        @JavascriptInterface fun ping(host: String, port: Int): Int = try {
            val t = System.nanoTime()
            Socket().use { it.connect(InetSocketAddress(host, port), 1500) }
            ((System.nanoTime() - t) / 1_000_000).toInt()
        } catch (e: Exception) { 999 }

        @JavascriptInterface fun connect(json: String) {
            pending = json
            val i = VpnService.prepare(this@MainActivity) // системный диалог разрешения VPN
            if (i != null) startActivityForResult(i, 1) else start()
        }
        @JavascriptInterface fun disconnect() {
            startService(Intent(this@MainActivity, BlackVpnService::class.java).setAction("stop"))
        }
    }

    private fun start() = startForegroundService(
        Intent(this, BlackVpnService::class.java).setAction("start").putExtra("cfg", pending))

    override fun onActivityResult(r: Int, c: Int, d: Intent?) { if (r == 1 && c == RESULT_OK) start() }
}




class BlackVpnService : VpnService() {
    companion object { var onState: ((Boolean) -> Unit)? = null }
    private var tun: ParcelFileDescriptor? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == "stop") { stop(); return START_NOT_STICKY }
        notif()
        val s = JSONObject(i?.getStringExtra("cfg") ?: return START_NOT_STICKY)

        // TUN-интерфейс: именно он включает значок ключа VPN в статус-баре
        tun = Builder()
            .setSession("black VPN")
            .addAddress("10.8.0.2", 32)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("1.1.1.1").addDnsServer("8.8.8.8")
            .setMtu(1400)
            .addDisallowedApplication(packageName) // сам клиент ходит мимо туннеля
            .establish()

        // FILL: подними ядро sing-box (libbox.aar) на fd = tun!!.fd, конфиг ниже.
        // Без ядра трафик заходит в TUN и никуда не уходит — значок будет, интернета нет.
        val cfg = singboxConfig(s)
        // Libbox.newService(cfg, platformInterface).start()

        onState?.invoke(tun != null)
        return START_STICKY
    }

    // VLESS + Reality, порт 443: хорошо проходит DPI мобильных операторов (LTE)
    private fun singboxConfig(s: JSONObject) = """
    {"inbounds":[{"type":"tun","auto_route":false,"stack":"system"}],
     "outbounds":[{"type":"vless","server":"${s.getString("host")}","server_port":${s.getInt("port")},
       "uuid":"${s.getString("uuid")}","flow":"xtls-rprx-vision",
       "tls":{"enabled":true,"server_name":"${s.getString("sni")}",
         "utls":{"enabled":true,"fingerprint":"chrome"},
         "reality":{"enabled":true,"public_key":"${s.getString("pbk")}","short_id":"${s.getString("sid")}"}}}]}
    """.trimIndent()

    private fun stop() { tun?.close(); tun = null; onState?.invoke(false); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
    override fun onRevoke() = stop()

    private fun notif() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("v", "VPN", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, Notification.Builder(this, "v").setContentTitle("black VPN").setContentText("подключено")
            .setSmallIcon(android.R.drawable.ic_lock_lock).build())
    }
}

