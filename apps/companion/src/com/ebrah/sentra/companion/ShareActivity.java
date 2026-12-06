package com.ebrah.sentra.companion;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;
import org.json.JSONObject;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ShareActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        String text = getIntent().getStringExtra(Intent.EXTRA_TEXT);
        if (text == null) text = "";
        text = text.trim();
        try {
            JSONObject place = new JSONObject().put("name", getIntent().getStringExtra(Intent.EXTRA_SUBJECT) == null ? "Lugar compartido" : getIntent().getStringExtra(Intent.EXTRA_SUBJECT)).put("text", text);
            Matcher m = Pattern.compile("(?:[?&](?:ll|q|query)=|@|geo:)(-?\\d{1,2}(?:\\.\\d+)?)(?:%2[Cc]|,)(-?\\d{1,3}(?:\\.\\d+)?)").matcher(text);
            if (m.find()) { double lat = Double.parseDouble(m.group(1)), lon = Double.parseDouble(m.group(2)); if (Math.abs(lat)<=90 && Math.abs(lon)<=180) place.put("lat", lat).put("lon", lon); }
            boolean sent = !text.isEmpty() && CarService.sendPlace(place);
            Toast.makeText(this, sent ? "Enviando al carro" : "Conecta el carro y comparte otra vez", Toast.LENGTH_LONG).show();
        } catch (Exception e) { Toast.makeText(this, "No se pudo compartir", Toast.LENGTH_SHORT).show(); }
        finish();
    }
}
