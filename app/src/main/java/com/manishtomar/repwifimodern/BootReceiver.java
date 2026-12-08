package com.manishtomar.repwifimodern;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import org.json.JSONObject;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction()) ||
            Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) {

            SharedPreferences prefs = context.getSharedPreferences("RepWifiPrefs", Context.MODE_PRIVATE);
            boolean autoConnect = prefs.getBoolean("auto_connect", false);
            String lastSsid = prefs.getString("last_ssid", "");
            String savedJsonStr = prefs.getString("saved_networks", "{}");

            if (autoConnect && !lastSsid.isEmpty()) {
                new Thread(() -> {
                    try {
                        JSONObject root = new JSONObject(savedJsonStr);
                        if (root.has(lastSsid)) {
                            JSONObject net = root.getJSONObject(lastSsid);
                            RootWifiManager.connectWifi(
                                    context,
                                    lastSsid,
                                    net.optString("password", ""),
                                    net.optBoolean("hidden", false),
                                    net.optBoolean("useStatic", false),
                                    net.optString("ip", ""),
                                    net.optString("gateway", ""),
                                    net.optString("dns1", ""),
                                    net.optString("dns2", ""),
                                    net.optString("vpn", "")
                            );
                        }
                    } catch (Exception ignored) {}
                }).start();
            }
        }
    }
}
