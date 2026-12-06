package com.ebrah.sentra.bitacora;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

public class MainActivity extends Activity {
    private static final String BASE="content://com.ebrah.sentra.bitacora.provider/";
    private static final int BG=Color.rgb(244,240,233), INK=Color.rgb(35,31,26), GOLD=Color.rgb(148,111,46);
    private LinearLayout body, bar;
    private String selected;
    private static final class Row extends HashMap<String,String> {
        String s(String key) { String x=get(key); return x==null?"":x; }
        double n(String key) { try { return Double.parseDouble(s(key)); } catch(Exception e) { return 0; } }
    }
    @Override public void onCreate(Bundle b) { super.onCreate(b); profiles(); }
    private List<Row> read(String table) {
        List<Row> rows=new ArrayList<>();
        try (Cursor c=getContentResolver().query(Uri.parse(BASE+table),null,null,null,null)) {
            if(c==null) throw new IllegalStateException("Proveedor no disponible");
            while(c.moveToNext()) { Row r=new Row(); for(int i=0;i<c.getColumnCount();i++) r.put(c.getColumnName(i),c.isNull(i)?null:c.getString(i)); rows.add(r); }
        }
        return rows;
    }
    private TextView text(String s, int size) { TextView t=new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(INK); t.setPadding(12,10,12,10); return t; }
    private Button button(String label, Runnable action) { Button b=new Button(this); b.setText(label); b.setTextSize(17); b.setOnClickListener(v->action.run()); return b; }
    private void shell(String title) {
        LinearLayout root=new LinearLayout(this); root.setOrientation(1); root.setBackgroundColor(BG); root.setPadding(20,12,20,12); setContentView(root);
        bar=new LinearLayout(this); root.addView(bar); bar.addView(text(title,25),new LinearLayout.LayoutParams(0,-2,1)); bar.addView(button("Perfiles",this::profiles)); bar.addView(button("Todos los viajes",()->trips(null))); bar.addView(button("Exportar",this::exportRequest));
        ScrollView scroll=new ScrollView(this); root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1)); body=new LinearLayout(this); body.setOrientation(1); scroll.addView(body);
    }
    private void card(String label, Runnable click) { TextView t=text(label,20); t.setBackgroundColor(Color.rgb(255,252,246)); LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.setMargins(0,5,0,5); body.addView(t,lp); if(click!=null)t.setOnClickListener(v->click.run()); }
    private String date(String t) { try { return new SimpleDateFormat("dd/MM/yyyy h:mm a",Locale.getDefault()).format(new Date(Long.parseLong(t))); } catch(Exception e){return "—";} }
    private String fmt(double d) { return String.format(Locale.getDefault(),"%.1f",d); }
    private String duration(Row r) { return fmt(Math.max(0,r.n("end")-r.n("start"))/3600000.0)+" h"; }
    private void error(Exception e) { card("No se pudieron leer los datos. Verifica que el launcher esté instalado y firmado con la misma llave.\n"+e.getMessage(),null); }
    private void profiles() {
        shell("Bitácora · Perfiles");
        try {
            List<Row> trips=read("trips"); List<Row> drivers=read("drivers");
            if(drivers.isEmpty()) card("Todavía no hay viajes registrados.",null);
            for(Row d:drivers) { String addr=d.s("addr"); int count=0; double km=0,liters=0,hours=0,max=0,braking=0,acceleration=0,last=0;
                for(Row t:trips) if(addr.equals(t.s("driver_addr"))) {count++; km+=t.n("km"); liters+=t.n("liters"); hours+=Math.max(0,t.n("end")-t.n("start"))/3600000; max=Math.max(max,t.n("max_speed")); braking+=t.n("harsh_brake"); acceleration+=t.n("harsh_accel"); last=Math.max(last,t.n("start"));}
                final String name=d.s("name"); String summary=name+"   ✎\n"+count+" viajes · "+fmt(km)+" km · "+fmt(hours)+" h · "+(liters>0?fmt(km/liters):"—")+" km/l · máx. "+fmt(max)+" km/h\nFrenados: "+(km>0?fmt(braking*100/km):"—")+" /100 km · Acelerones: "+(km>0?fmt(acceleration*100/km):"—")+" /100 km · Último: "+(last>0?date(Long.toString((long)last)):"—");
                card(summary,()->new AlertDialog.Builder(this).setTitle(name).setItems(new String[]{"Ver viajes","Renombrar"},(dialog,which)->{if(which==0)trips(addr);else rename(addr,name);}).show());
            }
        } catch(Exception e) { error(e); }
    }
    private void rename(String addr,String name) { EditText input=new EditText(this); input.setSingleLine(); input.setText(name); new AlertDialog.Builder(this).setTitle("Nombre del conductor").setView(input).setNegativeButton("Cancelar",null).setPositiveButton("Guardar",(d,w)->{String n=input.getText().toString().trim(); if(n.isEmpty()) return; try {ContentValues v=new ContentValues();v.put("name",n);getContentResolver().update(Uri.parse(BASE+"drivers"),v,"addr=?",new String[]{addr});profiles();}catch(Exception e){Toast.makeText(this,"No se pudo guardar",Toast.LENGTH_LONG).show();}}).show(); }
    private void trips(String addr) {
        selected=addr; shell("Bitácora · Viajes");
        try { List<Row> list=read("trips"); Collections.sort(list,(a,b)->Double.compare(b.n("start"),a.n("start"))); int count=0;
            for(Row t:list) { if(addr!=null&&!addr.equals(t.s("driver_addr")))continue; count++; double l=t.n("liters"); card(date(t.s("start"))+"  ·  "+(t.s("end").isEmpty()?"En curso":duration(t))+"  ·  "+fmt(t.n("km"))+" km  ·  "+(l>0?fmt(t.n("km")/l):"—")+" km/l\nMáxima "+fmt(t.n("max_speed"))+" km/h  ·  Códigos: "+(t.s("codes").isEmpty()?"—":t.s("codes")),()->detail(t)); }
            if(count==0)card("No hay viajes.",null);
        }catch(Exception e){error(e);}
    }
    private void detail(Row t) {
        shell("Bitácora · Detalle"); String id=t.s("id");
        if (!t.s("end").isEmpty()) bar.addView(button("Borrar viaje",()->new AlertDialog.Builder(this).setMessage("¿Borrar este viaje y sus muestras y eventos?").setNegativeButton("Cancelar",null).setPositiveButton("Borrar",(d,w)->{try{getContentResolver().delete(Uri.parse(BASE+"trips"),"id=?",new String[]{id});trips(selected);}catch(Exception e){Toast.makeText(this,"No se pudo borrar",Toast.LENGTH_LONG).show();}}).show()));
        try { double l=t.n("liters"); card(date(t.s("start"))+" · "+(t.s("end").isEmpty()?"En curso":duration(t))+"\n"+fmt(t.n("km"))+" km · "+fmt(l)+" L · "+(l>0?fmt(t.n("km")/l):"—")+" km/l\nMáxima: "+fmt(t.n("max_speed"))+" km/h · "+fmt(t.n("max_rpm"))+" RPM · Promedio: "+fmt(t.n("avg_speed"))+" km/h\nRalentí: "+fmt(t.n("idle_s"))+" s · Acelerones: "+t.s("harsh_accel")+" · Frenados: "+t.s("harsh_brake")+"\nCódigos: "+t.s("codes"),null);
            List<Row> samples=new ArrayList<>(); for(Row r:read("samples"))if(id.equals(r.s("trip_id")))samples.add(r); Collections.sort(samples,Comparator.comparingDouble(r->r.n("t")));
            if(samples.isEmpty())card("No hay muestras disponibles para este viaje.",null); else for(String key:new String[]{"speed","rpm","fuel_rate"}) { body.addView(text(key.equals("speed")?"Velocidad (km/h)":key.equals("rpm")?"RPM":"Consumo (L/h)",20)); body.addView(new Chart(samples,key),new LinearLayout.LayoutParams(-1,180)); }
            body.addView(text("Eventos",22)); int count=0; for(Row e:read("events")) if(id.equals(e.s("trip_id"))) {count++;card(date(e.s("t"))+" · "+e.s("type")+" · "+e.s("detail"),null);} if(count==0)card("Sin eventos.",null);
        }catch(Exception e){error(e);}
    }
    private final class Chart extends View {
        final List<Row> rows; final String key; final Paint p=new Paint(3);
        Chart(List<Row> r,String k){super(MainActivity.this); rows=r;key=k;setBackgroundColor(Color.rgb(255,252,246));}
        @Override protected void onDraw(Canvas c) { super.onDraw(c); float left=65, top=15, right=getWidth()-15, bottom=getHeight()-30; double max=0; for(Row r:rows)if(!r.s(key).isEmpty())max=Math.max(max,r.n(key)); if(max<=0)max=1; double start=rows.get(0).n("t"), span=Math.max(1,rows.get(rows.size()-1).n("t")-start); p.setColor(INK);p.setTextSize(15);c.drawText(fmt(max),2,top+12,p);c.drawText("0",35,bottom,p);c.drawText("Tiempo →",right-80,getHeight()-6,p);p.setColor(GOLD);p.setStrokeWidth(2);float px=0,py=0;boolean have=false;for(Row r:rows){if(r.s(key).isEmpty()){have=false;continue;}float x=(float)(left+(right-left)*(r.n("t")-start)/span), y=(float)(bottom-(bottom-top)*r.n(key)/max);if(have)c.drawLine(px,py,x,y,p);px=x;py=y;have=true;} }
    }
    private void exportRequest() { if(checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},1);return;} export(); }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){super.onRequestPermissionsResult(request,permissions,grants);if(request==1){if(grants.length>0&&grants[0]==PackageManager.PERMISSION_GRANTED)export();else Toast.makeText(this,"Se necesita permiso de almacenamiento",Toast.LENGTH_LONG).show();}}
    private void export() {
        try { File dir=new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),"SentraBitacora/"+new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss",Locale.US).format(new Date())); if(!dir.mkdirs()&&!dir.isDirectory())throw new IOException("No se pudo crear la carpeta");
            for(String table:new String[]{"trips","samples","drivers","events"}) try(Cursor c=getContentResolver().query(Uri.parse(BASE+table),null,null,null,null); Writer out=new OutputStreamWriter(new FileOutputStream(new File(dir,table+".csv")),"UTF-8")) {
                if(c==null)throw new IOException("Proveedor no disponible"); String[] cols=c.getColumnNames(); for(int i=0;i<cols.length;i++){if(i>0)out.write(',');csv(out,cols[i]);}out.write("\r\n");
                SimpleDateFormat iso=new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX",Locale.US);
                while(c.moveToNext()){for(int i=0;i<cols.length;i++){if(i>0)out.write(',');if(!c.isNull(i)){String value=c.getString(i);if(Arrays.asList("start","end","t","first_seen","last_seen").contains(cols[i]))value=iso.format(new Date(Long.parseLong(value)));csv(out,value);}}out.write("\r\n");}
            }
            for(String name:new String[]{"trips.csv","samples.csv","drivers.csv","events.csv"}) android.media.MediaScannerConnection.scanFile(this,new String[]{new File(dir,name).getAbsolutePath()},null,null); new AlertDialog.Builder(this).setTitle("Exportación lista").setMessage(dir.getAbsolutePath()).setPositiveButton("Aceptar",null).show();
        }catch(Exception e){new AlertDialog.Builder(this).setTitle("No se pudo exportar").setMessage(e.toString()).setPositiveButton("Aceptar",null).show();}
    }
    private void csv(Writer w,String s)throws IOException {w.write('"');w.write(s.replace("\"","\"\""));w.write('"');}
}
