package com.manishtomar.repwifimodern;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbManager;
import com.topjohnwu.superuser.Shell;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

public class UsbUserSpaceManager {

    public static final String ACTION_USB_PERMISSION = "com.manishtomar.repwifimodern.USB_PERMISSION";
    private static final String KERNEL_FW_BASE = "https://git.kernel.org/pub/scm/linux/kernel/git/firmware/linux-firmware.git/plain/";

    public static String inspectAndPrepareUsb(Context context) {
        UsbManager usbManager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        if (usbManager == null) return "USB Host service not supported on this device.";

        HashMap<String, UsbDevice> deviceList = usbManager.getDeviceList();
        if (deviceList.isEmpty()) {
            return "No USB OTG Adapter detected! Plug in adapter and check OTG setting.";
        }

        StringBuilder sb = new StringBuilder("=== Android USB Host OTG Devices ===\n");
        for (UsbDevice device : deviceList.values()) {
            String vid = String.format("%04x", device.getVendorId());
            String pid = String.format("%04x", device.getProductId());
            sb.append("Device: ").append(device.getDeviceName()).append("\n")
              .append("VID:PID -> ").append(vid).append(":").append(pid).append("\n")
              .append("Chipset -> ").append(identifyChipset(vid, pid)).append("\n");

            if (!usbManager.hasPermission(device)) {
                PendingIntent pi = PendingIntent.getBroadcast(
                        context, 0, new Intent(ACTION_USB_PERMISSION), PendingIntent.FLAG_IMMUTABLE);
                usbManager.requestPermission(device, pi);
                sb.append("Status -> Requested USB Permission (Tap Allow on popup)\n\n");
            } else {
                UsbDeviceConnection conn = usbManager.openDevice(device);
                if (conn != null) {
                    sb.append("Status -> Connected! Native FD: ").append(conn.getFileDescriptor()).append("\n\n");
                    conn.close();
                }
            }
        }
        return sb.toString();
    }

    public static String autoFetchAndSetupDrivers(Context context) {
        UsbManager usbManager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        StringBuilder log = new StringBuilder("=== Auto-Fetching Open-Source Drivers ===\n");

        File cacheDir = new File(context.getCacheDir(), "fetched_fw");
        if (!cacheDir.exists()) cacheDir.mkdirs();

        String binDir = "/data/local/tmp/repwifi_us";
        Shell.cmd("mkdir -p " + binDir).exec();

        List<String> fwTargets = new ArrayList<>();

        // Check plugged-in OTG device first, otherwise fetch universal common pack
        if (usbManager != null && !usbManager.getDeviceList().isEmpty()) {
            for (UsbDevice device : usbManager.getDeviceList().values()) {
                String id = String.format("%04x:%04x", device.getVendorId(), device.getProductId());
                log.append("Detected Hardware: ").append(id).append(" (").append(identifyChipset(
                        String.format("%04x", device.getVendorId()),
                        String.format("%04x", device.getProductId()))).append(")\n");

                if (id.startsWith("0cf3:9271")) {
                    fwTargets.add("ath9k_htc/htc_9271-1.4.0.fw");
                } else if (id.startsWith("148f:")) {
                    fwTargets.add("rt2870.bin");
                    fwTargets.add("rt73.bin");
                } else if (id.startsWith("0bda:8179") || id.startsWith("0bda:f179")) {
                    fwTargets.add("rtlwifi/rtl8188eufw.bin");
                } else if (id.startsWith("0bda:8812") || id.startsWith("0bda:8821")) {
                    fwTargets.add("rtlwifi/rtl8821aefw.bin");
                    fwTargets.add("rtw88/rtw8821c_fw.bin");
                } else if (id.startsWith("0a12:") || id.startsWith("0bda:8771")) {
                    fwTargets.add("rtl_bt/rtl8761b_fw.bin");
                    fwTargets.add("rtl_bt/rtl8761b_config.bin");
                }
            }
        }

        // Fallback: If generic/unknown or no device plugged yet, fetch top universal open-source firmwares
        if (fwTargets.isEmpty()) {
            log.append("Fetching universal open-source Wi-Fi & BT firmware pack...\n");
            fwTargets.add("rt2870.bin");
            fwTargets.add("ath9k_htc/htc_9271-1.4.0.fw");
            fwTargets.add("rtlwifi/rtl8188eufw.bin");
            fwTargets.add("rtl_bt/rtl8761b_fw.bin");
            fwTargets.add("rtl_bt/rtl8761b_config.bin");
        }

        int successCount = 0;
        for (String remotePath : fwTargets) {
            String fileName = remotePath.substring(remotePath.lastIndexOf('/') + 1);
            File localFile = new File(cacheDir, fileName);
            boolean ok = downloadFile(KERNEL_FW_BASE + remotePath, localFile);
            if (ok) {
                Shell.cmd("cp \"" + localFile.getAbsolutePath() + "\" " + binDir + "/").exec();
                // Try placing in system firmware paths if root allows overlay/remount
                Shell.cmd("cp \"" + localFile.getAbsolutePath() + "\" /data/vendor/firmware/ 2>/dev/null").exec();
                log.append("Downloaded & Installed: ").append(fileName).append("\n");
                successCount++;
            } else {
                log.append("Failed to fetch: ").append(fileName).append("\n");
            }
        }

        log.append("\nTotal Firmware Ready: ").append(successCount).append("/").append(fwTargets.size()).append("\n");
        log.append("Re-initializing USB interfaces...\n");
        Shell.cmd("modprobe btusb 2>/dev/null; ip link set wlan1 up 2>/dev/null; hciconfig hci1 up 2>/dev/null").exec();

        Shell.Result netIf = Shell.cmd("ip link show | grep -E 'wlan1|tun0|hci1'").exec();
        if (!netIf.getOut().isEmpty()) {
            for (String line : netIf.getOut()) log.append("ACTIVE INTERFACE: ").append(line.trim()).append("\n");
        } else {
            log.append("Firmware placed in ").append(binDir).append(". Unplug & re-plug USB adapter now.\n");
        }

        return log.toString();
    }

    private static boolean downloadFile(String urlStr, File destFile) {
        try {
            URL url = new URL(urlStr);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("User-Agent", "RepWifiModern-Android");
            if (conn.getResponseCode() != 200) return false;

            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(destFile)) {
                byte[] buf = new byte[4096];
                int len;
                while ((len = in.read(buf)) > 0) {
                    out.write(buf, 0, len);
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static String runUserSpaceDrivers(Context context, String folderPath) {
        UsbManager usbManager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        if (usbManager == null || usbManager.getDeviceList().isEmpty()) {
            return "Plug in your USB Wi-Fi/BT adapter first!";
        }

        StringBuilder log = new StringBuilder("=== Starting User-Space USB Mode ===\n");
        String binDir = "/data/local/tmp/repwifi_us";
        Shell.cmd("mkdir -p " + binDir).exec();

        if (folderPath != null && !folderPath.trim().isEmpty()) {
            File dir = new File(folderPath);
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isFile()) {
                        Shell.cmd("cp \"" + f.getAbsolutePath() + "\" " + binDir + "/").exec();
                        Shell.cmd("chmod 755 " + binDir + "/\"" + f.getName() + "\"").exec();
                    }
                }
            }
        }

        Shell.cmd("mkdir -p /dev/net; [ ! -c /dev/net/tun ] && mknod /dev/net/tun c 10 200; chmod 666 /dev/net/tun").exec();

        for (UsbDevice device : usbManager.getDeviceList().values()) {
            String devPath = device.getDeviceName();
            Shell.cmd("chmod 666 " + devPath).exec();
            log.append("Unlocked USB Node: ").append(devPath).append("\n");

            String runCmd = String.format(
                "LD_LIBRARY_PATH=%s:$LD_LIBRARY_PATH; " +
                "for bin in %s/*; do " +
                "  case \"$bin\" in *.bin|*.fw|*.ko|*.so|*.txt) continue;; esac; " +
                "  if [ -x \"$bin\" ]; then \"$bin\" -d \"%s\" >/data/local/tmp/us_driver.log 2>&1 & echo \"Launched: $(basename $bin)\"; fi; " +
                "done", binDir, binDir, devPath
            );
            Shell.Result res = Shell.cmd(runCmd).exec();
            for (String line : res.getOut()) log.append(line).append("\n");
        }
        return log.toString();
    }

    private static String identifyChipset(String vid, String pid) {
        String id = vid + ":" + pid;
        if (id.startsWith("0bda:8812") || id.startsWith("0bda:881a")) return "Realtek RTL8812AU";
        if (id.startsWith("0bda:8813")) return "Realtek RTL8814AU";
        if (id.startsWith("0bda:8179") || id.startsWith("0bda:f179")) return "Realtek RTL8188EUS";
        if (id.startsWith("0cf3:9271")) return "Atheros AR9271";
        if (id.startsWith("148f:5370") || id.startsWith("148f:3070")) return "Ralink RT5370/RT3070";
        if (id.startsWith("0a12:0001")) return "CSR 4.0 USB Bluetooth";
        if (id.startsWith("0bda:8771")) return "Realtek RTL8761B Bluetooth 5.0";
        return "USB Device (" + id + ")";
    }
}
