package com.manishtomar.repwifimodern;

import android.content.Context;
import android.content.Intent;
import com.topjohnwu.superuser.Shell;
import java.io.File;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.List;

public class RootWifiManager {

    public static boolean isRootAvailable() {
        return Shell.getShell().isRoot();
    }

    public static String getActiveInterface() {
        Shell.Result res = Shell.cmd("ip link show | grep -E 'wlan[0-9]+' | awk -F: '{print $2}' | tr -d ' '").exec();
        if (res.isSuccess() && !res.getOut().isEmpty()) {
            for (String iface : res.getOut()) {
                if (iface.equals("wlan1")) return "wlan1";
            }
            return res.getOut().get(0);
        }
        return "wlan0";
    }

    public static List<String> scanNetworks() {
        List<String> ssids = new ArrayList<>();
        Shell.cmd("cmd wifi set-wifi-enabled enabled").exec();
        Shell.cmd("cmd wifi start-scan").exec();
        try { Thread.sleep(2500); } catch (InterruptedException ignored) {}

        Shell.Result res = Shell.cmd("cmd wifi list-scan-results").exec();
        if (res.isSuccess()) {
            for (String line : res.getOut()) {
                if (line.trim().isEmpty() || line.startsWith("BSSID")) continue;
                String[] parts = line.trim().split("\\s{2,}");
                if (parts.length >= 5) {
                    String ssid = parts[4].trim();
                    if (!ssid.isEmpty() && !ssids.contains(ssid)) {
                        ssids.add(ssid);
                    }
                }
            }
        }
        return ssids;
    }

    public static String connectWifi(Context context, String ssid, String password, boolean isHidden,
                                     boolean useStatic, String ipCidr, String gateway, String dns1, String dns2,
                                     String vpnProfile) {
        StringBuilder log = new StringBuilder();
        String iface = getActiveInterface();
        log.append("Interface: ").append(iface).append("\n");

        String hiddenFlag = isHidden ? " -h" : "";
        String security = password.isEmpty() ? "open" : "wpa2";
        String cmd = password.isEmpty()
                ? String.format("cmd wifi connect-network \"%s\" %s%s", ssid, security, hiddenFlag)
                : String.format("cmd wifi connect-network \"%s\" %s \"%s\"%s", ssid, security, password, hiddenFlag);

        Shell.Result connectRes = Shell.cmd(cmd).exec();
        log.append("Connect CMD: ").append(connectRes.isSuccess() ? "Success" : "Failed").append("\n");

        try { Thread.sleep(3000); } catch (InterruptedException ignored) {}

        if (useStatic && !ipCidr.isEmpty()) {
            Shell.cmd("ip addr flush dev " + iface).exec();
            Shell.Result ipRes = Shell.cmd("ip addr add " + ipCidr + " dev " + iface).exec();
            log.append("Static IP: ").append(ipRes.isSuccess() ? ipCidr : "Failed").append("\n");

            if (!gateway.isEmpty()) {
                Shell.cmd("ip route add default via " + gateway + " dev " + iface).exec();
                log.append("Gateway: ").append(gateway).append("\n");
            }
            if (!dns1.isEmpty()) {
                String dnsCmd = dns2.isEmpty()
                        ? String.format("ndc resolver setnetdns %s \"\" %s", iface, dns1)
                        : String.format("ndc resolver setnetdns %s \"\" %s %s", iface, dns1, dns2);
                Shell.cmd(dnsCmd).exec();
                log.append("DNS Set: ").append(dns1).append(" ").append(dns2).append("\n");
            }
        }

        if (vpnProfile != null && !vpnProfile.trim().isEmpty()) {
            boolean vpnStarted = launchOpenVpn(context, vpnProfile.trim());
            log.append("OpenVPN (").append(vpnProfile).append("): ")
               .append(vpnStarted ? "Launched" : "App not found").append("\n");
        }

        return log.toString();
    }

    public static boolean launchOpenVpn(Context context, String profileName) {
        try {
            Intent vpnIntent = new Intent("android.intent.action.MAIN");
            vpnIntent.setClassName("de.blinkt.openvpn", "de.blinkt.openvpn.api.ConnectVPN");
            vpnIntent.putExtra("de.blinkt.openvpn.api.profileName", profileName);
            vpnIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(vpnIntent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static String getCurrentIp() {
        String iface = getActiveInterface();
        Shell.Result res = Shell.cmd("ip -4 addr show " + iface + " | grep -oP '(?<=inet\\s)\\d+(\\.\\d+){3}'").exec();
        if (res.isSuccess() && !res.getOut().isEmpty()) {
            return res.getOut().get(0);
        }
        return "Disconnected";
    }

    public static void disconnect() {
        Shell.cmd("cmd wifi set-wifi-enabled disabled").exec();
        try { Thread.sleep(1000); } catch (InterruptedException ignored) {}
        Shell.cmd("cmd wifi set-wifi-enabled enabled").exec();
    }

    public static void resetEngine() {
        Shell.cmd("killall wpa_supplicant").exec();
        Shell.cmd("cmd wifi set-wifi-enabled disabled").exec();
        try { Thread.sleep(1500); } catch (InterruptedException ignored) {}
        Shell.cmd("cmd wifi set-wifi-enabled enabled").exec();
    }

    public static String dumpLogsToFile(Context context, String logs) {
        try {
            File dir = context.getExternalFilesDir(null);
            File logFile = new File(dir, "repwifi_logs.txt");
            FileWriter writer = new FileWriter(logFile, false);
            writer.write(logs);
            writer.close();
            return logFile.getAbsolutePath();
        } catch (Exception e) {
            return null;
        }
    }
}
