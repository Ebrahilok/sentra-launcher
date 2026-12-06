package com.ebrah.sentra;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Diagnóstico en el hilo propietario del enlace OBD. */
final class CarScan {
    private static final String TAG = "SentraScan";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    interface Listener { void changed(String progress, Report report); }
    static final class Module {
        int id; boolean answered; String note = ""; final List<String> codes = new ArrayList<>();
        Module(int id) { this.id = id; }
        String name() { return id == 0x7e0 ? "Motor" : id == 0x7e1 || id == 0x7e2 ? "Transmisión CVT" : id == 0x740 ? "ABS/VDC" : String.format(Locale.ROOT, "Módulo 0x%03X", id); }
    }
    static final class Report {
        long date; String monitors = "Sin datos", freeze = "Sin datos"; final List<Module> modules = new ArrayList<>();
        boolean active() { for (Module m : modules) for (String c : m.codes) if (c.contains("activo ahora")) return true; return false; }
    }
    private final Context context; private final Listener listener; private final SharedPreferences prefs;
    private CarScan(Context c, Listener l) { context = c.getApplicationContext(); listener = l; prefs = context.getSharedPreferences("car_scan", Context.MODE_PRIVATE); }
    private void update(String s, Report r) { if (listener != null) { Report snapshot = load(context); MAIN.post(() -> listener.changed(s, snapshot)); } }
    static boolean start(Context c, boolean rediscover, int clearId, Listener l) {
        CarScan scan = new CarScan(c, l);
        return ObdService.runScan(new ObdService.ScanJob() {
            public void run(ObdService.Link link) throws Exception { scan.run(link, rediscover, clearId); }
            public void failed(String reason) { Log.e(TAG, "Escaneo interrumpido: " + reason); scan.update("Error: " + reason, load(scan.context)); }
        });
    }
    private String cmd(ObdService.Link link, String command) throws Exception {
        Log.d(TAG, ">> " + command); String raw = "";
        try { raw = ObdService.command(link, command, 3000); return raw; }
        finally { Log.d(TAG, "<< " + raw); }
    }
    private void setup(ObdService.Link link, int id) throws Exception {
        int response = id + (id >= 0x7e0 ? 8 : 0x20);
        for (String s : new String[]{String.format(Locale.ROOT,"ATSH%03X",id), String.format(Locale.ROOT,"ATCRA%03X",response), String.format(Locale.ROOT,"ATFCSH%03X",id), "ATFCSD300000", "ATFCSM1"}) {
            String r = cmd(link,s); if (!r.toUpperCase(Locale.ROOT).contains("OK")) throw new java.io.IOException("ELM rechazó " + s);
        }
    }
    private static String payload(String raw) {
        String compact = raw.toUpperCase(Locale.ROOT).replaceAll("[\\s>]", "");
        if (compact.matches("[0-9A-F]{3}0:.*")) {
            int length = Integer.parseInt(compact.substring(0, 3), 16);
            StringBuilder data = new StringBuilder(); int pos = 3, next = 0;
            while (pos < compact.length()) {
                if (pos + 2 > compact.length() || compact.charAt(pos + 1) != ':'
                        || Character.digit(compact.charAt(pos), 16) != next) return "";
                int start = pos + 2, end = compact.indexOf(':', start);
                end = end < 0 ? compact.length() : end - 1;
                if (end < start) return "";
                String frame = compact.substring(start, end);
                if (!frame.matches("[0-9A-F]+") || (frame.length() & 1) != 0
                        || frame.length() > (pos == 3 ? 12 : 14)) return "";
                data.append(frame); pos = end; next = (next + 1) & 15;
            }
            return data.length() < length * 2 ? "" : data.substring(0, length * 2);
        }
        StringBuilder block = new StringBuilder(); int next = 0;
        for (String line : raw.toUpperCase(Locale.ROOT).split("[\\r\\n>]+")) {
            line = line.replaceAll("\\s+", "");
            if (line.matches("[0-9A-F]:[0-9A-F]+")) {
                int n = Character.digit(line.charAt(0),16); if (n != next) return "";
                block.append(line.substring(2)); next = (next + 1) & 15;
            } else if (line.matches("[0-9A-F]{4,}") && (line.length() & 1) == 0) {
                if (line.startsWith("59") || line.startsWith("7F") || line.startsWith("50") || line.startsWith("7E") || line.startsWith("54") || line.startsWith("57") || line.startsWith("58") || line.startsWith("42")) return line;
            }
        }
        return block.toString();
    }
    private static boolean positive(String r, String prefix) { return payload(r).startsWith(prefix); }
    private void run(ObdService.Link link, boolean rediscover, int clearId) throws Exception {
        Report report = clearId == -2 ? new Report() : load(context);
        if (report == null) report = new Report();
        try {
            for (String s : new String[]{"ATSP6", "ATH0", "ATS0", "ATCAF1", "ATAT0", "ATST19"}) if (!cmd(link,s).toUpperCase(Locale.ROOT).contains("OK")) throw new java.io.IOException("ELM rechazó " + s);
            if (clearId == -2) {
                report = new Report(); List<Integer> ids = new ArrayList<>();
                String cache = rediscover ? "" : prefs.getString("ids", "");
                if (!cache.isEmpty()) for (String id : cache.split(",")) try { ids.add(Integer.parseInt(id,16)); } catch (NumberFormatException ignored) { }
                boolean discovery = ids.isEmpty();
                // engine, CVT and ABS sleep with the ignition off: always try them even if a cached list lacks them
                if (!discovery) for (int must : new int[]{0x7e0, 0x7e1, 0x7e2, 0x740}) if (!ids.contains(must)) ids.add(0, must);
                if (discovery) { for (int i=0x7e0;i<=0x7e7;i++) ids.add(i); for (int i=0x740;i<=0x75f;i++) ids.add(i); }
                StringBuilder found = new StringBuilder();
                for (int id : ids) {
                    update(String.format(Locale.ROOT,"Buscando 0x%03X (%d/%d)",id,ids.indexOf(id)+1,ids.size()), report);
                    setup(link,id);
                    String probe = payload(cmd(link,"3E00"));
                    boolean answer = probe.startsWith("7E") || probe.startsWith("7F3E");
                    if (!answer) { probe = payload(cmd(link,"10C0")); answer = probe.startsWith("50C0") || probe.startsWith("7F10"); }
                    if (!answer && id == 0x7e0) answer = ObdService.ElmParser.parsePid(cmd(link,"0101"), 1, 4) != null;
                    if (!answer) { Log.d(TAG,String.format(Locale.ROOT,"0x%03X no contestó a 3E00 ni 10C0",id)); { Module m = new Module(id); m.note = "No contestó"; report.modules.add(m); } continue; }
                    if (found.length()>0) found.append(','); found.append(String.format(Locale.ROOT,"%03X",id));
                    Module m = new Module(id); m.answered=true; report.modules.add(m);
                    update("Leyendo " + m.name(), report); read(link,m);
                }
                // the list only grows: modules that sleep with the ignition off must stay in it
                java.util.Set<String> known = new java.util.TreeSet<>();
                for (String id : prefs.getString("ids", "").split(",")) if (!id.isEmpty()) known.add(id);
                for (String id : found.toString().split(",")) if (!id.isEmpty()) known.add(id);
                boolean engineAnswered = found.indexOf("7E0") >= 0;
                // only trust a first discovery done with the engine awake; otherwise keep scanning everything
                if (engineAnswered || !prefs.getString("ids", "").isEmpty()) prefs.edit().putString("ids", android.text.TextUtils.join(",", known)).apply();
                setup(link,0x7e0); engineDetails(link,report);
            } else {
                for (Module m : report.modules) if (clearId == -1 || m.id == clearId) {
                    update("Borrando " + m.name(), report); setup(link,m.id);
                    String result = cmd(link,m.id == 0x7e0 ? "04" : "14FFFFFF");
                    boolean ok = m.id == 0x7e0 ? result.replaceAll("\\s", "").contains("44") : positive(result,"54");
                    if (!ok && m.id != 0x7e0) { cmd(link,"10C0"); ok=positive(cmd(link,"14FFFFFF"),"54"); if (!ok) ok=positive(cmd(link,"14FF00"),"54"); }
                    m.codes.clear(); m.note = ok ? "Borrado confirmado; lectura posterior" : "No se confirmó el borrado"; read(link,m);
                }
                setup(link,0x7e0); engineDetails(link,report);
            }
            report.date=System.currentTimeMillis(); save(context,report);
        } finally {
            Exception failure = null;
            for (String s : new String[]{"ATFCSM0","ATAT1","ATST32","ATSH7E0","ATCRA7E8"}) try { String r=cmd(link,s); if (!r.toUpperCase(Locale.ROOT).contains("OK")) throw new java.io.IOException("ELM rechazó " + s); } catch (Exception e) { failure=e; }
            if (failure != null) throw failure;
        }
        update("Informe actualizado",report);
    }
    private void read(ObdService.Link link, Module m) throws Exception {
        if (m.id == 0x7e0) {
            for (String[] mode : new String[][]{{"03","guardado"},{"07","pendiente"},{"0A","permanente"}}) {
                if (!addEngineCodes(m, cmd(link,mode[0]), Integer.parseInt(mode[0],16)+0x40, mode[1])) m.note += " Lectura " + mode[0] + " incompleta.";
            } return;
        }
        String p=payload(cmd(link,"1902FF"));
        if (p.startsWith("7F19")) { cmd(link,"10C0"); p=payload(cmd(link,"1902FF")); }
        if (addUdsCodes(m, p)) return;
        String kwp=payload(cmd(link,"17FF00")); if (!kwp.startsWith("57")) kwp=payload(cmd(link,"1800FF00"));
        if ((kwp.startsWith("57") || kwp.startsWith("58")) && kwp.length() >= 4) {
            int count = Integer.parseInt(kwp.substring(2,4),16);
            if (kwp.length() == 4 + count * 6) {
                for (int i=0; i<count; i++) {
                    int pos=4+i*6, a=Integer.parseInt(kwp.substring(pos,pos+2),16), b=Integer.parseInt(kwp.substring(pos+2,pos+4),16);
                    if ((a|b)==0) continue;
                    String code=String.format(Locale.ROOT,"%c%X%X%02X","PCBU".charAt(a>>6),(a>>4)&3,a&15,b);
                    m.codes.add(code+" · estado KWP 0x"+kwp.substring(pos+4,pos+6)+" · "+description(code));
                }
                m.note += " Formato KWP por confirmar en el vehículo.";
                return;
            }
        }
        m.note += kwp.startsWith("57") || kwp.startsWith("58") ? " Respuesta KWP de formato desconocido: " + kwp : " No se pudieron leer códigos UDS/KWP.";
        Log.d(TAG,m.name()+": "+m.note);
    }
    static boolean addEngineCodes(Module m, String raw, int response, String state) {
        String[] codes = ObdService.ElmParser.parseCodes(raw, response);
        if (codes == null) return false;
        for (String code : codes) m.codes.add(code + " · " + state + " · " + description(code));
        return true;
    }
    static boolean addUdsCodes(Module m, String p) {
        if (p.startsWith("5902") && p.length()>=6 && (p.length()-6)%8==0) {
            for (int i=6;i+8<=p.length();i+=8) {
                int a=Integer.parseInt(p.substring(i,i+2),16), b=Integer.parseInt(p.substring(i+2,i+4),16), status=Integer.parseInt(p.substring(i+6,i+8),16);
                if ((a|b)==0 || (status & 0x0D)==0) continue; // only active, pending or stored faults; 0x40 etc. = test not run yet
                String code=String.format(Locale.ROOT,"%c%X%X%02X","PCBU".charAt(a>>6),(a>>4)&3,a&15,b);
                String state=((status&1)!=0 ? "activo ahora " : "")+((status&8)!=0 ? "guardado " : "")+((status&4)!=0 ? "pendiente " : "");
                m.codes.add(code+"-"+p.substring(i+4,i+6)+" · "+(state.isEmpty()?"estado 0x"+p.substring(i+6,i+8):state.trim())+" · "+description(code));
            } return true;
        }
        return false;
    }
    private void engineDetails(ObdService.Link link, Report r) throws Exception {
        byte[] b=ObdService.ElmParser.parsePid(cmd(link,"0101"),1,4);
        if (b != null) {
            int count = b[0]&127;
            StringBuilder s=new StringBuilder("MIL "+((b[0]&128)!=0?"encendida":"apagada")+" · "+count+(count == 1 ? " código\n" : " códigos\n"));
            String[] names={"Fallas de encendido","Sistema de combustible","Componentes integrales"};
            for(int i=0;i<3;i++) s.append(names[i]).append(": ").append((b[1]&(1<<i))==0?"no aplica":(b[1]&(1<<(i+4)))!=0?"no listo":"listo").append('\n');
            String[] spark={"Catalizador","Catalizador calentado","Sistema evaporativo","Aire secundario","Refrigerante de A/C","Sensor de oxígeno","Calentador de sensor de oxígeno","EGR/VVT"};
            String[] diesel={"Catalizador NMHC","Reducción NOx/SCR","Reservado","Sobrealimentación","Reservado","Sensor de gases de escape","Filtro de partículas","EGR/VVT"};
            String[] labels=(b[1]&8)!=0?diesel:spark;
            for(int i=0;i<8;i++) s.append(labels[i]).append(": ").append((b[2]&(1<<i))==0?"no aplica":(b[3]&(1<<i))!=0?"no listo":"listo").append('\n');
            r.monitors=s.toString();
        } else r.monitors="0101 no disponible";
        StringBuilder f=new StringBuilder();
        for (String[] pid : new String[][]{{"02","Código"},{"04","Carga"},{"05","Refrigerante"},{"0C","RPM"},{"0D","Velocidad"},{"0F","Admisión"},{"10","MAF"},{"11","Acelerador"}}) {
            String p=payload(cmd(link,"02"+pid[0]+"00")); String prefix="42"+pid[0]+"00";
            if (!p.startsWith(prefix) || p.length()<8) continue;
            int a=Integer.parseInt(p.substring(6,8),16), v=p.length()>=10?Integer.parseInt(p.substring(8,10),16):0; String value;
            switch(pid[0]) { case "02": value=(a|v)==0?"Sin código":String.format(Locale.ROOT,"%c%X%X%02X","PCBU".charAt(a>>6),(a>>4)&3,a&15,v); break; case "04": case "11": value=String.format(Locale.ROOT,"%.1f %%",a*100f/255); break; case "05": case "0F": value=(a-40)+" °C"; break; case "0C": value=((a*256+v)/4)+" rpm"; break; case "0D": value=a+" km/h"; break; default: value=String.format(Locale.ROOT,"%.2f g/s",(a*256+v)/100f); }
            f.append(pid[1]).append(": ").append(value).append('\n');
        }
        r.freeze=f.length()==0?"Cuadro congelado no disponible":f.toString();
    }
    static String description(String code) {
        switch(code) {
            case "C1103": return "Circuito del sensor de rueda delantero derecho"; case "C1104": return "Circuito del sensor de rueda delantero izquierdo";
            case "C1105": return "Circuito del sensor de rueda trasero derecho"; case "C1106": return "Circuito del sensor de rueda trasero izquierdo";
            case "P0101": return "Rango o funcionamiento del sensor de flujo de aire"; case "P0102": return "Señal baja del sensor de flujo de aire"; case "P0103": return "Señal alta del sensor de flujo de aire";
            case "P0115": return "Circuito del sensor de temperatura del refrigerante"; case "P0128": return "Temperatura del refrigerante por debajo de la regulación del termostato";
            case "P0171": return "Mezcla demasiado pobre, banco 1"; case "P0172": return "Mezcla demasiado rica, banco 1";
            case "P0300": return "Fallas de encendido aleatorias o múltiples"; case "P0301": case "P0302": case "P0303": case "P0304": return "Falla de encendido en cilindro " + code.charAt(4);
            case "P0420": return "Eficiencia del catalizador por debajo del umbral, banco 1"; case "P0442": return "Fuga pequeña en el sistema evaporativo"; case "P0455": return "Fuga grande en el sistema evaporativo";
            case "P0500": return "Circuito del sensor de velocidad del vehículo"; case "P0562": return "Voltaje bajo del sistema"; case "P0700": return "Sistema de control de la transmisión solicita encender la luz de falla";
            case "U0100": return "Pérdida de comunicación con el módulo del motor"; case "U0101": return "Pérdida de comunicación con el módulo de la transmisión";
            default: return "Código del fabricante (sin descripción)";
        }
    }
    private static void save(Context c, Report r) throws Exception {
        JSONObject o=new JSONObject(); o.put("date",r.date); o.put("monitors",r.monitors); o.put("freeze",r.freeze); JSONArray a=new JSONArray();
        for(Module m:r.modules) { JSONObject x=new JSONObject(); x.put("id",m.id); x.put("answered",m.answered); x.put("note",m.note); x.put("codes",new JSONArray(m.codes)); a.put(x); } o.put("modules",a);
        c.getSharedPreferences("car_scan",Context.MODE_PRIVATE).edit().putString("report",o.toString()).apply();
    }
    static Report load(Context c) {
        try { String raw=c.getSharedPreferences("car_scan",Context.MODE_PRIVATE).getString("report",""); if(raw.isEmpty()) return null;
            JSONObject o=new JSONObject(raw); Report r=new Report(); r.date=o.getLong("date"); r.monitors=o.getString("monitors"); r.freeze=o.getString("freeze"); JSONArray a=o.getJSONArray("modules");
            for(int i=0;i<a.length();i++) { JSONObject x=a.getJSONObject(i); Module m=new Module(x.getInt("id")); m.answered=x.getBoolean("answered"); m.note=x.getString("note"); JSONArray codes=x.getJSONArray("codes"); for(int j=0;j<codes.length();j++) m.codes.add(codes.getString(j)); r.modules.add(m); } return r;
        } catch(Exception e) { Log.e(TAG,"Informe inválido",e); return null; }
    }
}
