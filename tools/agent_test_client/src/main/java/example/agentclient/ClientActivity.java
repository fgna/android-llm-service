package example.agentclient;

import android.app.Activity;
import android.content.*;
import android.os.*;
import android.widget.*;
import de.fgna.androidllmservice.ILlmService;
import de.fgna.androidllmservice.ILlmStreamCallback;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.*;

/** Synthetic-only client. Provider credentials and configuration never cross Binder. */
public class ClientActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private ILlmService service;
    private String request;
    private TextView output;
    private Spinner profiles;
    private final ArrayList<String> ids = new ArrayList<>();
    private boolean bound;
    private final ServiceConnection connection = new ServiceConnection() {
        public void onServiceConnected(ComponentName name, IBinder binder) { service = ILlmService.Stub.asInterface(binder); show("Bound. Discover profiles, then authorize one synthetic request."); }
        public void onServiceDisconnected(ComponentName name) { service = null; show("Service disconnected"); }
    };
    private void show(String text) { runOnUiThread(() -> output.setText(text)); }
    private void button(LinearLayout layout, String text, Runnable action) {
        Button button = new Button(this); button.setText(text); button.setOnClickListener(v -> action.run()); layout.addView(button);
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout layout = new LinearLayout(this); layout.setOrientation(LinearLayout.VERTICAL);
        profiles = new Spinner(this); output = new TextView(this);
        layout.addView(profiles); layout.addView(output);
        button(layout, "Discover authorized agents", () -> worker.execute(() -> {
            try {
                if (service == null) { show("Service is not bound"); return; }
                JSONArray all = new JSONArray(service.getProviderProfilesJson());
                ArrayList<String> labels = new ArrayList<>(), found = new ArrayList<>();
                for (int i = 0; i < all.length(); i++) {
                    JSONObject profile = all.getJSONObject(i);
                    if ("agent".equals(profile.optString("type")) && profile.optBoolean("ready")) {
                        found.add(profile.getString("id"));
                        labels.add(profile.getString("label") + " / " + profile.optString("engine") + " / " + profile.getString("modelName"));
                    }
                }
                runOnUiThread(() -> { ids.clear(); ids.addAll(found); profiles.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, labels)); });
                show(found.isEmpty() ? "No authorized ready agents. Approve this app's signer in Android LLM Service." : "Choose an agent. Running the synthetic prompt may incur provider charges.");
            } catch (Exception failure) { show("Discovery failed: " + failure.getClass().getSimpleName()); }
        }));
        button(layout, "Authorize and run: Reply with OK.", () -> {
            int selected = profiles.getSelectedItemPosition();
            if (selected < 0 || selected >= ids.size()) { show("Choose an authorized agent first"); return; }
            final String id = ids.get(selected), nextRequest = UUID.randomUUID().toString();
            request = nextRequest;
            worker.execute(() -> {
                try {
                    if (service == null || service.getApiVersion() < 4) { show("Agent API v4 or newer required"); return; }
                    service.getAgentCapabilitiesForProfile(id);
                    service.generateAgentStreaming(nextRequest, id, "Reply with OK.", "[]", null, new ILlmStreamCallback.Stub() {
                        public void onToken(String delta) { runOnUiThread(() -> output.append(delta)); }
                        public void onSuccess(String text, long init, long generation, boolean cold, String provider, String model) { show(provider + " / " + model + "\n" + text); }
                        public void onError(String code, String message) { show(code); }
                    });
                } catch (Exception failure) { show("Request denied/failed: " + failure.getClass().getSimpleName()); }
            });
        });
        button(layout, "Cancel request", () -> worker.execute(() -> { try { if (service != null && request != null) show("Cancelled: " + service.cancelRequest(request)); } catch (RemoteException failure) { show("Cancel failed"); } }));
        setContentView(layout);
        bound = bindService(new Intent("de.fgna.androidllmservice.BIND").setComponent(new ComponentName("de.fgna.androidllmservice", "de.fgna.androidllmservice.LlmBinderService")), connection, BIND_AUTO_CREATE);
        if (!bound) show("Install Android LLM Service first");
    }
    @Override public void onDestroy() {
        if (bound) unbindService(connection);
        worker.shutdownNow();
        super.onDestroy();
    }
}
