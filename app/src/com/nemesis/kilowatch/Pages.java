package com.nemesis.kilowatch;

/** The remote pages: a PIN form and the status page (which reads /api/status every 5 s). */
final class Pages {
    private Pages() {}

    private static final String HEAD = "<!doctype html><html><head><meta charset=utf-8>"
        + "<meta name=viewport content='width=device-width,initial-scale=1'><title>Kilowatch</title><style>"
        + "body{margin:0;background:#080D12;color:#E8EDF2;font:16px -apple-system,system-ui,Segoe UI,Roboto,sans-serif}"
        + ".w{max-width:440px;margin:0 auto;padding:28px 20px}"
        + ".b{display:flex;align-items:center;gap:10px;color:#3DC4E6;font-weight:600;letter-spacing:.08em;font-size:13px}"
        + ".c{background:linear-gradient(160deg,#1C2A37,#0F171F);border:1px solid #22303D;border-radius:18px;padding:20px;margin-top:16px}"
        + ".l{color:#A9B4C0;font-size:12px;letter-spacing:.08em;text-transform:uppercase}"
        + ".r{display:flex;justify-content:space-between;padding:10px 0;border-top:1px solid #1E2A36}.r:first-child{border:0}.r>span:first-child{white-space:nowrap;margin-right:12px}.r>span+span{text-align:right}"
        + ".r>span:first-child{color:#A9B4C0}"
        + "input{width:100%;box-sizing:border-box;font-size:28px;letter-spacing:.3em;text-align:center;background:#0A1016;color:#E8EDF2;border:1px solid #2A3A48;border-radius:12px;padding:14px}"
        + "button{margin-top:14px;width:100%;font-size:18px;padding:14px;border:0;border-radius:26px;background:#3DC4E6;color:#06161C;font-weight:600}"
        + "</style></head><body><div class=w><div class=b>&#9889; KILOWATCH</div>";

    static String pin(String msg) {
        return HEAD + "<div class=c><div class=l>Enter the PIN</div><p style='color:#A9B4C0;margin:8px 0 16px'>It's on the car's screen: Kilowatch &rsaquo; Remote.</p>"
            + "<form action=/login method=get><input name=pin inputmode=numeric autocomplete=off maxlength=6 autofocus>"
            + (msg == null ? "" : "<p style='color:#E8A33A'>" + msg + "</p>")
            + "<button>Open</button></form></div></div></body></html>";
    }

    static String status() {
        return HEAD
            + "<div class=c style='display:flex;align-items:center;gap:20px'>"
            + "<svg width=120 height=120 viewBox='0 0 120 120'><circle cx=60 cy=60 r=50 fill=none stroke='#1E2C38' stroke-width=10 />"
            + "<circle id=ring cx=60 cy=60 r=50 fill=none stroke='#3DC4E6' stroke-width=10 stroke-linecap=round stroke-dasharray='0 400' transform='rotate(-90 60 60)'/>"
            + "<text id=soc x=60 y=68 text-anchor=middle fill='#E8EDF2' font-size=28>—</text></svg>"
            + "<div><div id=t style='font-size:30px;font-weight:300'>…</div><div id=s style='color:#A9B4C0;margin-top:4px'></div></div></div>"
            + "<div class=c><div id=rows></div></div>"
            + "<div id=ctl class=c style='display:none'></div>"
            + "<p id=u style='color:#8D99A6;font-size:13px;margin-top:14px'></p>"
            + "<p id=f style='color:#8D99A6;font-size:13px'></p></div>"
            + "<script>"
            + "var T={ac:'Charging',dc:'Fast charging',waiting:'Plugged in, waiting',done:'Charge complete',stopped:'Charging stopped',"
            + "v2l:'V2L on',idle:'Parked',unplugged:'Not plugged in',unknown:'Waiting for the car'};"
            + "function f(v,d){return v==null?'—':(+v).toFixed(d)}"
            + "function dur(m){if(m==null)return'—';return m<60?m+' min':Math.floor(m/60)+' hr '+('0'+m%60).slice(-2)+' min'}"
            + "function row(a,b){return '<div class=r><span>'+a+'</span><span>'+b+'</span></div>'}"
            + "function go(){fetch('/api/status',{cache:'no-store'}).then(function(r){if(r.status==401){location.reload();throw 0}return r.json()}).then(function(j){"
            + "var warm=j.conditioning&&!j.charging;"
            + "var c=warm||j.state=='dc'||j.state=='stopped'||j.state=='v2l'?'#E8A33A':j.state=='unplugged'?'#8D99A6':'#3DC4E6';"
            + "document.getElementById('ring').setAttribute('stroke',c);"
            + "document.getElementById('ring').setAttribute('stroke-dasharray',(j.battery==null?0:j.battery*3.1416)+' 400');"
            + "document.getElementById('soc').textContent=j.battery==null?'—':Math.round(j.battery)+'%';"
            + "document.getElementById('t').textContent=warm?'Warming the battery':(T[j.state]||j.state);"
            + "var lim=j.state=='dc'?j.limit_dc:j.limit_ac;"
            + "document.getElementById('s').textContent=(j.charging?f(j.power_kw,1)+' kW · ':'')+(lim?'limit '+lim+'%':'');"
            + "var h='';if(j.charging){h+=row('Power',f(j.power_kw,1)+(j.power_estimated?' kW (estimated)':' kW'))+row('Time to limit',dur(j.minutes_left));"
            + "if(j.minutes_left!=null)h+=row('Ready by',new Date(j.time+j.minutes_left*60000).toLocaleTimeString([],{hour:'numeric',minute:'2-digit'}))}"
            + "if(j.session_kwh!=null)h+=row('Added this session',f(j.session_kwh,1)+' kWh');"
            + "h+=row('Range',f(j.range,0)+' '+j.range_unit)+row('AC limit',j.limit_ac==null?'—':j.limit_ac+'%')+row('DC limit',j.limit_dc==null?'—':j.limit_dc+'%');"
            + "if(j.battery_temp_c!=null)h+=row('Battery temperature',(j.temp_unit?j.temp_unit=='F':j.range_unit=='mi')?Math.round(j.battery_temp_c*1.8+32)+'°F':j.battery_temp_c+'°C');"
            + "if(j.conditioning!=null)h+=row('Battery conditioning',j.conditioning?'Running':'Not running');"
            + "var P={starting:'Asked the car to warm the battery',on:'Warming the battery',stopping:'Cancelling'};"
            + "if(P[j.precondition])h+=row('Preconditioning',P[j.precondition]);"
            + "if(j.full_charge=='once'||j.full_charge=='monthly')h+=row(j.full_charge=='once'?'100% once':'Monthly full charge','To 100%'+(j.full_charge_back?', then back to '+j.full_charge_back:''));"
            + "if(j.place)h+=row('Place',j.place);"
            + "if(j.month_kwh!=null)h+=row('This month',f(j.month_kwh,1)+' kWh · $'+f(j.month_cost,2)+(j.month_free_kwh>=0.05?' · '+f(j.month_free_kwh,1)+' kWh free':''));"
            + "if(j.last_session_kwh!=null)h+=row('Last session',f(j.last_session_kwh,1)+' kWh, '+new Date(j.last_session_end).toLocaleString([],{month:'short',day:'numeric',hour:'numeric',minute:'2-digit'}));"
            + "function t(x){return new Date(x).toLocaleString([],{month:'short',day:'numeric',hour:'numeric',minute:'2-digit'})}"
            + "function x(v){var d=document.createElement('i');d.textContent=v;return d.innerHTML}"
            + "if(j.smart_charging=='planned')h+=row('Smart charging',(j.smart_ready?'Ready by '+new Date(j.smart_ready).toLocaleTimeString([],{hour:'numeric',minute:'2-digit'}):'Planned')+(j.smart_limit?' · to '+j.smart_limit+'%':''));"
            + "if(j.next_trip_battery!=null)h+=row(x(j.next_trip_to)+' and back','about '+j.next_trip_battery+'%');"
            + "if(j.last_drive_end){var v=j.last_drive_vs_usual,w=j.last_drive_from&&j.last_drive_to?j.last_drive_from+' \u2192 '+j.last_drive_to:'',g=v==null||Math.abs(v)<8?'':' · <span style=\"color:'+(v>0?'#F5B550':'#5FD69C')+'\">'+f(Math.abs(v),0)+'% '+(v>0?'more':'less')+' than usual</span>';"
            + "h+=row('Last drive',(w?x(w)+'<br>':'')+f(j.last_drive_distance,1)+' '+j.range_unit+' · '+f(j.last_drive_kwh,1)+' kWh'+g+(j.last_drive_recovered_kwh?'<br>'+f(j.last_drive_recovered_kwh,1)+' kWh recovered':'')+'<br>'+t(j.last_drive_end))}"
            + "if(j.month_drive_distance)h+=row('Driven this month',f(j.month_drive_distance,0)+' '+j.range_unit+' · '+f(j.month_drive_kwh,1)+' kWh');"
            + "if(j.battery_health!=null)h+=row('Battery health',j.battery_health+'%');"
            + "if(j.charge_port=='open')h+=row('Charge port','Open');"
            + "document.getElementById('rows').innerHTML=h;"
            + "var c2=document.getElementById('ctl'),ft=document.getElementById('f');"
            + "if(!j.control){c2.style.display='none';ft.textContent='Status only: stopping a charge from here is switched off in the car.'}"
            + "else{c2.style.display='block';ft.textContent='Stopping lowers the charge limit to the 10% step at or below the battery, so the car ends the charge. Resume puts your limits back.';"
            + "if(!busy){if(j.stopped)c2.innerHTML='<div class=l>Stopped from here</div><button onclick=\"act(\\'resume\\')\">Resume charging</button>'+msg();"
            + "else if(j.can_stop)c2.innerHTML='<button style=\"background:#E8A33A\" onclick=\"act(\\'stop\\')\">Stop charging</button>'+msg();"
            + "else c2.innerHTML='<div class=l>Stop charging</div><p style=\"color:#8D99A6;margin:8px 0 0\">Not now: '+(j.stop_note||'')+'.</p>'+msg()}}"
            + "document.getElementById('u').textContent='Updated '+new Date(j.time).toLocaleTimeString();"
            + "}).catch(function(e){if(e!==0)document.getElementById('u').textContent='The car is off or out of reach. Trying again…'})}"
            + "var busy=false,last='';function msg(){return last?'<p style=\"color:#C3CCD5;margin:12px 0 0\">'+last+'</p>':''}"
            + "function act(w){if(w=='stop'&&!confirm('Stop charging? The charge limit is lowered so the car ends the charge.'))return;"
            + "busy=true;document.getElementById('ctl').innerHTML='<p>Sending to the car\u2026</p>';"
            + "fetch('/api/'+w,{method:'POST',headers:{'X-Kilowatch':'1'},credentials:'same-origin'}).then(function(r){return r.json()})"
            + ".then(function(r){last=r.message}).catch(function(){last='The car didn\\'t answer.'}).then(function(){busy=false;go()})}"
            + "go();setInterval(go,5000);</script></body></html>";
    }
}
