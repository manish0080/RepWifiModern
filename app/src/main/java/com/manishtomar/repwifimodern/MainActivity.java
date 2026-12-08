package com.manishtomar.repwifimodern;

import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.text.InputType;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.topjohnwu.superuser.Shell;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    static {
        Shell.enableVerboseLogging = false;
        Shell.setDefaultBuilder(Shell.Builder.create().setFlags(Shell.FLAG_MOUNT_MASTER));
    }

    private TextView txtStatus, txtLog;
    private Spinner spinnerScanned, spinnerSaved;
    private EditText editSsid, editPassword, editStaticIp, editGateway, editDns1, editDns2, editVpnProfile;
    private CheckBox chkShowPass, chkHidden, chkStaticIp, chkAutoConnect;
    private LinearLayout layoutStaticIp;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final List<String> scannedList = new ArrayList<>();
    private final List<String> savedList = new ArrayList<>();
    private ArrayAdapter<String> scannedAdapter, savedAdapter;
    private SharedPreferences prefs;

    private final ActivityResultLauncher<Uri> folderPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), uri -> {
                if (uri != null) {
                    String realPath = resolveTreeUriToPath(uri);
                    prefs.edit().putString("driver_folder_path", realPath).apply();
                    txtLog.setText("✅ Selected Folder:\n" + realPath + "\n\nAb 'Auto-Fetch & Save' (ya 'Load .ko') par tap karein!");
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        ScrollView rootView = findViewById(R.id.rootScrollView);
        ViewCompat.setOnApplyWindowInsetsListener(rootView, (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(
                systemBars.left + 32,
                systemBars.top + 24,
                systemBars.right + 32,
                systemBars.bottom + 32
            );
            return insets;
        });

        prefs = getSharedPreferences("RepWifiPrefs", MODE_PRIVATE);

        txtStatus = findViewById(R.id.txtStatus);
        txtLog = findViewById(R.id.txtLog);
        spinnerScanned = findViewById(R.id.spinnerScanned);
        spinnerSaved = findViewById(R.id.spinnerSaved);
        editSsid = findViewById(R.id.editSsid);
        editPassword = findViewById(R.id.editPassword);
        editStaticIp = findViewById(R.id.editStaticIp);
        editGateway = findViewById(R.id.editGateway);
        editDns1 = findViewById(R.id.editDns1);
        editDns2 = findViewById(R.id.editDns2);
        editVpnProfile = findViewById(R.id.editVpnProfile);
        chkShowPass = findViewById(R.id.chkShowPass);
        chkHidden = findViewById(R.id.chkHidden);
        chkStaticIp = findViewById(R.id.chkStaticIp);
        chkAutoConnect = findViewById(R.id.chkAutoConnect);
        layoutStaticIp = findViewById(R.id.layoutStaticIp);

        Button btnPickFolder = findViewById(R.id.btnPickFolder);
        Button btnStartUserSpace = findViewById(R.id.btnStartUserSpace);
        Button btnCheckUsb = findViewById(R.id.btnCheckUsb);
        Button btnLoadDrivers = findViewById(R.id.btnLoadDrivers);
        Button btnUsbBtOn = findViewById(R.id.btnUsbBtOn);
        Button btnUsbBtScan = findViewById(R.id.btnUsbBtScan);
        Button btnScan = findViewById(R.id.btnScan);
        Button btnDisconnect = findViewById(R.id.btnDisconnect);
        Button btnDeleteSaved = findViewById(R.id.btnDeleteSaved);
        Button btnConnect = findViewById(R.id.btnConnect);
        Button btnResetEngine = findViewById(R.id.btnResetEngine);
        Button btnDumpLogs = findViewById(R.id.btnDumpLogs);

        // Rename buttons clearly for the 2-step workflow
        btnPickFolder.setText("1. Select Folder");
        btnStartUserSpace.setText("2. Auto-Fetch & Run");

        chkAutoConnect.setChecked(prefs.getBoolean("auto_connect", false));
        chkAutoConnect.setOnCheckedChangeListener((b, checked) ->
                prefs.edit().putBoolean("auto_connect", checked).apply());

        chkShowPass.setOnCheckedChangeListener((b, checked) -> {
            if (checked) {
                editPassword.setInputType(InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
            } else {
                editPassword.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            }
            editPassword.setSelection(editPassword.getText().length());
        });

        chkStaticIp.setOnCheckedChangeListener((b, checked) ->
                layoutStaticIp.setVisibility(checked ? View.VISIBLE : View.GONE));

        scannedList.add("Tap 'Scan Wi-Fi'...");
        scannedAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, scannedList);
        spinnerScanned.setAdapter(scannedAdapter);
        spinnerScanned.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                String sel = scannedList.get(pos);
                if (!sel.startsWith("Tap ") && !sel.equals("No networks found")) {
                    editSsid.setText(sel);
                }
            }
            @Override
            public void onNothingSelected(AdapterView<?> p) {}
        });

        savedAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, savedList);
        spinnerSaved.setAdapter(savedAdapter);
        refreshSavedSpinner();
        spinnerSaved.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                String sel = savedList.get(pos);
                if (!sel.equals("Select Saved Network...")) {
                    loadNetworkDetails(sel);
                }
            }
            @Override
            public void onNothingSelected(AdapterView<?> p) {}
        });

        btnDeleteSaved.setOnClickListener(v -> {
            String sel = spinnerSaved.getSelectedItem().toString();
            if (!sel.equals("Select Saved Network...")) deleteSavedNetwork(sel);
        });

        // Step 1: Select any folder on phone
        btnPickFolder.setOnClickListener(v -> folderPickerLauncher.launch(null));

        // Step 2: Download drivers into that folder, run user-space, or show full diagnostic guide
        btnStartUserSpace.setOnClickListener(v -> {
            String folder = prefs.getString("driver_folder_path", "");
            txtStatus.setText("Fetching & Initializing...");
            txtLog.setText("Checking USB adapter and fetching open-source drivers into your folder...");
            executor.execute(() -> {
                String fetchRes = UsbUserSpaceManager.autoFetchAndSetupDrivers(this, folder);
                String runRes = UsbUserSpaceManager.runUserSpaceDrivers(this, folder);
                runOnUiThread(() -> {
                    txtLog.setText(fetchRes + "\n" + runRes);
                    txtStatus.setText("Diagnostic & Setup Complete");
                });
            });
        });

        btnCheckUsb.setOnClickListener(v -> {
            String usbInfo = UsbUserSpaceManager.inspectAndPrepareUsb(this);
            executor.execute(() -> {
                String rootInfo = RootWifiManager.checkUsbHardware();
                runOnUiThread(() -> txtLog.setText(usbInfo + "\n" + rootInfo));
            });
        });

        btnLoadDrivers.setOnClickListener(v -> {
            String folder = prefs.getString("driver_folder_path", "");
            if (folder.isEmpty()) {
                Toast.makeText(this, "Pehle '1. Select Folder' se folder chunein!", Toast.LENGTH_SHORT).show();
                folderPickerLauncher.launch(null);
            } else {
                executor.execute(() -> {
                    String res = RootWifiManager.loadDriversFromFolder(folder);
                    runOnUiThread(() -> txtLog.setText(res));
                });
            }
        });

        btnUsbBtOn.setOnClickListener(v -> executor.execute(() -> {
            String res = RootWifiManager.enableUsbBluetooth();
            runOnUiThread(() -> {
                txtLog.setText(res);
                txtStatus.setText("USB Bluetooth Command Executed");
            });
        }));

        btnUsbBtScan.setOnClickListener(v -> {
            txtStatus.setText("Scanning USB Bluetooth...");
            executor.execute(() -> {
                String res = RootWifiManager.scanUsbBluetooth();
                runOnUiThread(() -> {
                    txtLog.setText(res);
                    txtStatus.setText("BT Scan Complete");
                });
            });
        });

        btnScan.setOnClickListener(v -> runScan());
        btnConnect.setOnClickListener(v -> runConnect());
        btnDisconnect.setOnClickListener(v -> runDisconnect());
        btnResetEngine.setOnClickListener(v -> runResetEngine());
        btnDumpLogs.setOnClickListener(v -> {
            String path = RootWifiManager.dumpLogsToFile(this, txtLog.getText().toString());
            Toast.makeText(this, path != null ? "Saved: " + path : "Log save failed", Toast.LENGTH_LONG).show();
        });

        checkInitialStatus();
    }

    private String resolveTreeUriToPath(Uri treeUri) {
        String path = treeUri.getPath();
        if (path == null) return "";
        if (path.contains(":")) {
            String[] split = path.split(":", 2);
            String storageId = split[0];
            String subPath = split[1];
            if (storageId.endsWith("primary")) {
                return Environment.getExternalStorageDirectory().getAbsolutePath() + "/" + subPath;
            } else {
                String uuid = storageId.substring(storageId.lastIndexOf('/') + 1);
                return "/storage/" + uuid + "/" + subPath;
            }
        }
        return path;
    }

    private void refreshSavedSpinner() {
        savedList.clear();
        savedList.add("Select Saved Network...");
        try {
            JSONObject root = new JSONObject(prefs.getString("saved_networks", "{}"));
            Iterator<String> keys = root.keys();
            while (keys.hasNext()) savedList.add(keys.next());
        } catch (Exception ignored) {}
        savedAdapter.notifyDataSetChanged();
    }

    private void loadNetworkDetails(String ssid) {
        try {
            JSONObject root = new JSONObject(prefs.getString("saved_networks", "{}"));
            if (root.has(ssid)) {
                JSONObject net = root.getJSONObject(ssid);
                editSsid.setText(ssid);
                editPassword.setText(net.optString("password", ""));
                chkHidden.setChecked(net.optBoolean("hidden", false));
                chkStaticIp.setChecked(net.optBoolean("useStatic", false));
                editStaticIp.setText(net.optString("ip", ""));
                editGateway.setText(net.optString("gateway", ""));
                editDns1.setText(net.optString("dns1", "185.121.177.177"));
                editDns2.setText(net.optString("dns2", "169.239.202.202"));
                editVpnProfile.setText(net.optString("vpn", ""));
            }
        } catch (Exception ignored) {}
    }

    private void saveNetworkDetails(String ssid, String pass, boolean hidden, boolean useStatic,
                                    String ip, String gw, String dns1, String dns2, String vpn) {
        try {
            JSONObject root = new JSONObject(prefs.getString("saved_networks", "{}"));
            JSONObject net = new JSONObject();
            net.put("password", pass);
            net.put("hidden", hidden);
            net.put("useStatic", useStatic);
            net.put("ip", ip);
            net.put("gateway", gw);
            net.put("dns1", dns1);
            net.put("dns2", dns2);
            net.put("vpn", vpn);
            root.put(ssid, net);
            prefs.edit()
                 .putString("saved_networks", root.toString())
                 .putString("last_ssid", ssid)
                 .apply();
            refreshSavedSpinner();
        } catch (Exception ignored) {}
    }

    private void deleteSavedNetwork(String ssid) {
        try {
            JSONObject root = new JSONObject(prefs.getString("saved_networks", "{}"));
            root.remove(ssid);
            prefs.edit().putString("saved_networks", root.toString()).apply();
            refreshSavedSpinner();
            Toast.makeText(this, "Deleted: " + ssid, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {}
    }

    private void checkInitialStatus() {
        executor.execute(() -> {
            boolean root = RootWifiManager.isRootAvailable();
            String ip = root ? RootWifiManager.getCurrentIp() : "No Root";
            String iface = root ? RootWifiManager.getActiveInterface() : "N/A";
            runOnUiThread(() -> {
                if (!root) {
                    txtStatus.setText("Non-Rooted Mode (Install on Rooted phone for USB Control)");
                } else {
                    txtStatus.setText("Root OK | Interface: " + iface + " | IP: " + ip);
                }
            });
        });
    }

    private void runScan() {
        txtStatus.setText("Scanning networks...");
        executor.execute(() -> {
            List<String> results = RootWifiManager.scanNetworks();
            runOnUiThread(() -> {
                scannedList.clear();
                if (results.isEmpty()) scannedList.add("No networks found");
                else scannedList.addAll(results);
                scannedAdapter.notifyDataSetChanged();
                txtStatus.setText("Scan Complete (" + results.size() + " found)");
            });
        });
    }

    private void runConnect() {
        String ssid = editSsid.getText().toString().trim();
        String pass = editPassword.getText().toString();
        if (ssid.isEmpty()) {
            Toast.makeText(this, "SSID cannot be empty", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean hidden = chkHidden.isChecked();
        boolean useStatic = chkStaticIp.isChecked();
        String ipCidr = editStaticIp.getText().toString().trim();
        String gw = editGateway.getText().toString().trim();
        String dns1 = editDns1.getText().toString().trim();
        String dns2 = editDns2.getText().toString().trim();
        String vpn = editVpnProfile.getText().toString().trim();

        saveNetworkDetails(ssid, pass, hidden, useStatic, ipCidr, gw, dns1, dns2, vpn);
        txtStatus.setText("Connecting to " + ssid + "...");

        executor.execute(() -> {
            String log = RootWifiManager.connectWifi(this, ssid, pass, hidden, useStatic, ipCidr, gw, dns1, dns2, vpn);
            String currentIp = RootWifiManager.getCurrentIp();
            runOnUiThread(() -> {
                txtLog.setText(log);
                txtStatus.setText("Status: " + currentIp);
            });
        });
    }

    private void runDisconnect() {
        txtStatus.setText("Disconnecting...");
        executor.execute(() -> {
            RootWifiManager.disconnect();
            runOnUiThread(() -> txtStatus.setText("Status: Disconnected"));
        });
    }

    private void runResetEngine() {
        txtStatus.setText("Resetting Wi-Fi & BT Engine...");
        executor.execute(() -> {
            RootWifiManager.resetEngine();
            runOnUiThread(() -> txtStatus.setText("Engine Reset Complete"));
        });
    }
}
