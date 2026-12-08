package com.manishtomar.repwifimodern;

import android.content.Context;
import android.content.Intent;
import com.topjohnwu.superuser.Shell;
import java.io.File;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class RootWifiManager {

    public static boolean isRootAvailable() {
        return Shell.getShell().isRoot();
    }

    public static String checkUsbHardware() {
        StringBuilder sb = new StringBuilder();
        Shell.Result lsusb = Shell.cmd("lsusb").exec();
        sb.append("=== USB OTG Devices ===\n");
        if (lsusb.isSuccess() && !lsusb.getOut().isEmpty()) {
            for (String line : lsusb.getOut()) sb.append(line).append("\n");
        } else {
            sb.append("No lsusb output / No OTG device\n");
        }

        Shell.Result wlan = Shell.cmd("ip link show | grep -E 'wlan[0-9]+'").exec();
        sb.append("\n=== Wi-Fi Interfaces ===\n");
        for (String line : wlan.getOut()) sb.append(line.trim()).append("\n");

        Shell.Result bt = Shell.cmd("hciconfig -a 2>/dev/null || ls /sys/class/bluetooth/").exec();
        sb.append("\n=== Bluetooth Interfaces ===\n");
        for (String line : bt.getOut()) sb.append(line.trim()).append("\n");

        return sb.toString();
    }

    public static String loadDriversFromFolder(String folderPath) {
        if (folderPath == null || folderPath.trim().isEmpty()) {
            return "No folder selected. Tap 'Load USB Drivers' to pick a folder.";
        }

        File driverDir = new File(folderPath);
        if (!driverDir.exists() || !driverDir.isDirectory()) {
            return "Folder not accessible: " + folderPath;
        }

        File[] files = driverDir.listFiles((dir, name) -> name.toLowerCase().endsWith(".ko"));
        if (files == null || files.length == 0) {
            return "Folder: " + folderPath + "\nNo .ko driver files found inside this folder.";
        }

        // Core dependencies (cfg80211, mac80211) ko pehle load karne ke liye sort karein
        Arrays.sort(files, (a, b) -> {
            String n1 = a.getName().toLowerCase();
            String n2 = b.getName().toLowerCase();
            if (n1.contains("cfg80211")) return -1;
            if (n2.contains("cfg80211")) return 1;
            if (n1.contains("mac80211")) return -1;
            if (n2.contains("mac80211")) return 1;
            return n1.compareTo(n2);
        });

        StringBuilder sb = new StringBuilder("Selected Folder:\n" + folderPath + "\n\n");
        for (File ko : files) {
            Shell.Result res = Shell.cmd("insmod \"" + ko.getAbsolutePath() + "\" 2>&1").exec();
            sb.append(ko.getName()).append(" -> ");
            if (res.isSuccess()) {
                sb.append("Loaded OK\n");
            } else {
                String err = res.getOut().isEmpty() ? "Failed" : res.getOut().get(0);
                sb.append("Error: ").append(err).append("\n");
            }
        }
        return sb.toString();
    }

    public static String enableUsbBluetooth() {
        StringBuilder sb = new StringBuilder();
        Shell.cmd("modprobe btusb 2>/dev/null").exec();
        Shell.Result hci1 = Shell.cmd("hciconfig hci1 up 2>&1").exec();
        if (hci1.isSuccess()) {
            sb.append("USB Bluetooth (hci1) is UP and Active!\n");
        } else {
            Shell.Result hci0 = Shell.cmd("hciconfig hci0 up 2>&1").exec();
            sb.append("hci1 not found. hci0 status: ").append(hci0.isSuccess() ? "UP" : "Failed").append("\n");
        }
        Shell.cmd("cmd bluetooth_manager enable").exec();
        return sb.toString();
    }

    public static String scanUsbBluetooth() {
        StringBuilder sb = new StringBuilder("Scanning Bluetooth (5 sec)...\n");
        Shell.Result scan = Shell.cmd("timeout 5 hcitool -i hci1 scan 2>/dev/null || timeout 5 hcitool scan 2>/dev/null").exec();
        if (scan.isSuccess() && !scan.getOut().isEmpty()) {
            for (String line : scan.getOut()) sb.append(line).append("\n");
        } else {
            sb.append("No external BT devices found or hcitool missing in ROM.\n");
        }
        return sb.toString();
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
        String iface = getActiveInterface();

        if (iface.equals("wlan1")) {
            Shell.cmd("ip link set wlan1 up").exec();
            Shell.Result iwRes = Shell.cmd("iw dev wlan1 scan | grep 'SSID:' | sed 's/.*SSID: //'").exec();
            if (iwRes.isSuccess()) {
                for (String s : iwRes.getOut()) {
                    if (!s.trim().isEmpty() && !ssids.contains(s.trim())) ssids.add(s.trim());
                }
            }
        }

        if (ssids.isEmpty()) {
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
                        if (!ssid.isEmpty() && !ssids.contains(ssid)) ssids.add(ssid);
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
        log.append("Using Interface: ").append(iface).append("\n");

        if (iface.equals("wlan1")) {
            Shell.cmd("ip link set wlan1 up").exec();
            Shell.cmd("killall wpa_supplicant 2>/dev/null").exec();
            String confPath = "/data/local/tmp/repwifi_wpa.conf";
            String wpaConf = password.isEmpty()
                    ? String.format("ctrl_interface=/data/misc/wifi/sockets\nnetwork={\n  ssid=\"%s\"\n  key_mgmt=NONE\n  scan_ssid=%d\n}\n", ssid, isHidden ? 1 : 0)
                    : String.format("ctrl_interface=/data/misc/wifi/sockets\nnetwork={\n  ssid=\"%s\"\n  psk=\"%s\"\n  scan_ssid=%d\n}\n", ssid, password, isHidden ? 1 : 0);

            Shell.cmd("cat << 'EOF' > " + confPath + "\n" + wpaConf + "EOF").exec();
            Shell.Result wpaRes = Shell.cmd("wpa_supplicant -B -i wlan1 -c " + confPath).exec();
            log.append("USB wlan1 wpa_supplicant: ").append(wpaRes.isSuccess() ? "Started" : "Failed").append("\n");
            if (!useStatic) {
                Shell.cmd("dhclient wlan1 2>/dev/null || dhcpcd wlan1 2>/dev/null").exec();
            }
        } else {
            String hiddenFlag = isHidden ? " -h" : "";
            String security = password.isEmpty() ? "open" : "wpa2";
            String cmd = password.isEmpty()
                    ? String.format("cmd wifi connect-network \"%s\" %s%s", ssid, security, hiddenFlag)
                    : String.format("cmd wifi connect-network \"%s\" %s \"%s\"%s", ssid, security, password, hiddenFlag);
            Shell.Result connectRes = Shell.cmd(cmd).exec();
            log.append("Internal Wi-Fi CMD: ").append(connectRes.isSuccess() ? "Success" : "Failed").append("\n");
        }

        try { Thread.sleep(3000); } catch (InterruptedException ignored) {}

        if (useStatic && !ipCidr.isEmpty()) {
            Shell.cmd("ip addr flush dev " + iface).exec();
            Shell.Result ipRes = Shell.cmd("ip addr add " + ipCidr + " dev " + iface).exec();
            log.append("Static IP: ").append(ipRes.isSuccess() ? ipCidr : "Failed").append("\n");

            if (!gateway.isEmpty()) {
                Shell.cmd("ip route add default via " + gateway + " dev " + iface).exec();
            }
            if (!dns1.isEmpty()) {
                String dnsCmd = dns2.isEmpty()
                        ? String.format("ndc resolver setnetdns %s \"\" %s", iface, dns1)
                        : String.format("ndc resolver setnetdns %s \"\" %s %s", iface, dns1, dns2);
                Shell.cmd(dnsCmd).exec();
            }
        }

        if (vpnProfile != null && !vpnProfile.trim().isEmpty()) {
            boolean vpnStarted = launchOpenVpn(context, vpnProfile.trim());
            log.append("OpenVPN: ").append(vpnStarted ? "Launched" : "App not found").append("\n");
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
        String iface = getActiveInterface();
        if (iface.equals("wlan1")) {
            Shell.cmd("killall wpa_supplicant 2>/dev/null; ip link set wlan1 down").exec();
        } else {
            Shell.cmd("cmd wifi set-wifi-enabled disabled").exec();
            try { Thread.sleep(1000); } catch (InterruptedException ignored) {}
            Shell.cmd("cmd wifi set-wifi-enabled enabled").exec();
        }
    }

    public static void resetEngine() {
        Shell.cmd("killall wpa_supplicant 2>/dev/null").exec();
        Shell.cmd("ip link set wlan1 down 2>/dev/null; ip link set wlan1 up 2>/dev/null").exec();
        Shell.cmd("hciconfig hci1 reset 2>/dev/null").exec();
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
