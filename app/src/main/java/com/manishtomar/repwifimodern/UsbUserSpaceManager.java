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
            return buildDiagnosticReport("NO_USB_PLUGGED", "None", "None", "No folder selected");
        }

        StringBuilder sb = new StringBuilder("=== Android USB Host OTG Devices ===\n");
        for (UsbDevice device : deviceList.values()) {
            String vid = String.format("%04x", device.getVendorId());
            String pid = String.format("%04x", device.getProductId());
            sb.append("Device Path: ").append(device.getDeviceName()).append("\n")
              .append("VID:PID -> ").append(vid).append(":").append(pid).append("\n")
              .append("Chipset -> ").append(identifyChipset(vid, pid)).append("\n");

            if (!usbManager.hasPermission(device)) {
                PendingIntent pi = PendingIntent.getBroadcast(
                        context, 0, new Intent(ACTION_USB_PERMISSION), PendingIntent.FLAG_IMMUTABLE);
                usbManager.requestPermission(device, pi);
                sb.append("Status -> USB Permission Popup bheja gaya hai (Allow dabayein)\n\n");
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

    public static String autoFetchAndSetupDrivers(Context context, String selectedFolderPath) {
        UsbManager usbManager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        StringBuilder log = new StringBuilder("=== Smart Driver Auto-Fetch & Setup ===\n");

        // Decide where to save permanently (User selected folder or fallback app folder)
        File saveDir;
        if (selectedFolderPath != null && !selectedFolderPath.trim().isEmpty()) {
            saveDir = new File(selectedFolderPath);
        } else {
            saveDir = new File(context.getExternalFilesDir(null), "RepWifiDrivers");
        }
        if (!saveDir.exists()) saveDir.mkdirs();
        log.append("Save Folder: ").append(saveDir.getAbsolutePath()).append("\n\n");

        String binDir = "/data/local/tmp/repwifi_us";
        Shell.cmd("mkdir -p " + binDir).exec();

        // Check if USB adapter is plugged in
        if (usbManager == null || usbManager.getDeviceList().isEmpty()) {
            log.append("WARNING: Koi bhi USB Adapter phone mein nahi laga hai!\n\n");
            log.append(buildDiagnosticReport("NO_USB_PLUGGED", "N/A", "N/A", saveDir.getAbsolutePath()));
            return log.toString();
        }

        List<String> fwTargets = new ArrayList<>();
        String detectedId = "";
        String detectedChip = "";
        boolean isUnsupportedInFirmwareRepo = false;

        for (UsbDevice device : usbManager.getDeviceList().values()) {
            String vid = String.format("%04x", device.getVendorId());
            String pid = String.format("%04x", device.getProductId());
            detectedId = vid + ":" + pid;
            detectedChip = identifyChipset(vid, pid);
            log.append("Detected USB: ").append(detectedId).append(" -> ").append(detectedChip).append("\n");

            if (detectedId.startsWith("0cf3:9271")) {
                fwTargets.add("ath9k_htc/htc_9271-1.4.0.fw");
            } else if (detectedId.startsWith("148f:")) {
                fwTargets.add("rt2870.bin");
                fwTargets.add("rt73.bin");
            } else if (detectedId.startsWith("0bda:8179") || detectedId.startsWith("0bda:f179")) {
                fwTargets.add("rtlwifi/rtl8188eufw.bin");
            } else if (detectedId.startsWith("0bda:8812") || detectedId.startsWith("0bda:8821") || detectedId.startsWith("0bda:c811")) {
                fwTargets.add("rtlwifi/rtl8821aefw.bin");
                fwTargets.add("rtw88/rtw8821c_fw.bin");
            } else if (detectedId.startsWith("0a12:") || detectedId.startsWith("0bda:8771")) {
                fwTargets.add("rtl_bt/rtl8761b_fw.bin");
                fwTargets.add("rtl_bt/rtl8761b_config.bin");
            } else {
                isUnsupportedInFirmwareRepo = true;
            }
        }

        // If chipset is unknown or needs custom .ko / user-space binary
        if (isUnsupportedInFirmwareRepo || fwTargets.isEmpty()) {
            log.append("\n❌ ERROR: Is chipset ka direct firmware open-source repo mein nahi mila!\n\n");
            log.append(buildDiagnosticReport("DRIVER_NOT_FOUND", detectedId, detectedChip, saveDir.getAbsolutePath()));
            return log.toString();
        }

        int successCount = 0;
        for (String remotePath : fwTargets) {
            String fileName = remotePath.substring(remotePath.lastIndexOf('/') + 1);
            File targetFile = new File(saveDir, fileName);

            // Download directly into user's selected folder
            boolean ok = downloadFile(KERNEL_FW_BASE + remotePath, targetFile);
            if (ok && targetFile.exists()) {
                Shell.cmd("cp \"" + targetFile.getAbsolutePath() + "\" " + binDir + "/").exec();
                Shell.cmd("cp \"" + targetFile.getAbsolutePath() + "\" /data/vendor/firmware/ 2>/dev/null").exec();
                log.append("✅ Saved in Folder: ").append(fileName).append("\n");
                successCount++;
            } else {
                log.append("❌ Download Failed: ").append(fileName).append("\n");
            }
        }

        if (successCount == 0) {
            log.append("\n❌ Internet/Server Error: Driver files download nahi ho payin.\n\n");
            log.append(buildDiagnosticReport("DOWNLOAD_FAILED", detectedId, detectedChip, saveDir.getAbsolutePath()));
            return log.toString();
        }

        log.append("\nSaari files aapke folder mein save ho gayi hain!\n");
        log.append("Checking kernel interface (wlan1 / hci1)...\n");
        Shell.cmd("modprobe btusb 2>/dev/null; ip link set wlan1 up 2>/dev/null; hciconfig hci1 up 2>/dev/null").exec();

        Shell.Result netIf = Shell.cmd("ip link show | grep -E 'wlan1|tun0|hci1'").exec();
        if (!netIf.getOut().isEmpty()) {
            for (String line : netIf.getOut()) log.append("🎉 ACTIVE: ").append(line.trim()).append("\n");
        } else {
            log.append("\n⚠️ Firmware save ho gaya hai, par Stock Kernel mein driver module missing hai.\n\n");
            log.append(buildDiagnosticReport("STOCK_KERNEL_NO_DRIVER", detectedId, detectedChip, saveDir.getAbsolutePath()));
        }

        return log.toString();
    }

    private static String buildDiagnosticReport(String errorType, String vidPid, String chipset, String saveFolder) {
        Shell.Result kVerRes = Shell.cmd("uname -r").exec();
        String kernelVer = kVerRes.getOut().isEmpty() ? "Unknown (Root required)" : kVerRes.getOut().get(0);

        StringBuilder guide = new StringBuilder();
        guide.append("========================================\n");
        guide.append("📋 DIAGNOSTIC & SOLUTION GUIDE\n");
        guide.append("========================================\n");

        if ("NO_USB_PLUGGED".equals(errorType)) {
            guide.append("1. ISSUE KYA HAI:\n")
                 .append("   Phone mein koi bhi external USB Wi-Fi ya Bluetooth adapter detect nahi hua.\n\n")
                 .append("2. KESE THIK HOGA:\n")
                 .append("   • OTG Cable se USB adapter lagayein.\n")
                 .append("   • Phone ki Settings > OTG Connection ko ON karein.\n")
                 .append("   • Phir 'Detect USB OTG' ya 'Auto-Fetch Drivers' dabayein.\n\n");
        } else if ("DRIVER_NOT_FOUND".equals(errorType) || "STOCK_KERNEL_NO_DRIVER".equals(errorType)) {
            guide.append("1. ISSUE KYA HAI:\n")
                 .append("   • Adapter ID: ").append(vidPid).append(" (").append(chipset).append(")\n")
                 .append("   • Phone Kernel: ").append(kernelVer).append("\n")
                 .append("   • Aapke phone ke Stock Kernel mein is USB chipset ka driver built-in nahi hai.\n\n")
                 .append("2. KYA NEED HAI:\n")
                 .append("   • Aapko apne exact kernel version (").append(kernelVer).append(") ke liye compiled '.ko' driver files (cfg80211.ko, mac80211.ko, aur chipset driver) YA user-space ARM64 binary chahiye.\n\n")
                 .append("3. KAHAN SE DOWNLOAD KARKE KAHAN SAVE KARNA HAI:\n")
                 .append("   • Source 1 (Firmware): https://git.kernel.org/pub/scm/linux/kernel/git/firmware/linux-firmware.git\n")
                 .append("   • Source 2 (Drivers): https://github.com/morrownr/USB-WiFi (ya apne device ka Kali NetHunter Kernel zip XDA se download karke uske /modules folder se .ko files nikalein).\n")
                 .append("   • Save Location: Un files ko is folder mein dalein:\n     -> ").append(saveFolder).append("\n")
                 .append("   • Phir app mein 'Load .ko (Custom)' button dabayein.\n\n");
        } else if ("DOWNLOAD_FAILED".equals(errorType)) {
            guide.append("1. ISSUE KYA HAI:\n")
                 .append("   Open-source server (git.kernel.org) se connection nahi ban paya.\n\n")
                 .append("2. KESE THIK HOGA:\n")
                 .append("   • Mobile data / Wi-Fi internet check karein aur dobara 'Auto-Fetch Drivers' dabayein.\n\n");
        }

        guide.append("4. KAUN SI COMPANY KE USB ADAPTERS SUPPORT KARTE HAIN:\n")
             .append("   • Best Plug & Play (Wi-Fi): TP-Link TL-WN722N (v1 only - Atheros AR9271), Alfa AWUS036NHA, Ralink RT5370 / RT3070 generic dongles.\n")
             .append("   • Dual-Band / User-Space: Alfa AWUS036ACH / TP-Link Archer T4U (Realtek RTL8812AU).\n")
             .append("   • USB Bluetooth: TP-Link UB400 (CSR 4.0) ya TP-Link UB500 (Realtek RTL8761B).\n")
             .append("   • Avoid Karein: TP-Link TL-WN722N v2/v3 (RTL8188EUS) aur MediaTek MT7601U (inko custom kernel ke bina chalana mushkil hota hai).\n");

        return guide.toString();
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
            return buildDiagnosticReport("NO_USB_PLUGGED", "N/A", "N/A",
                    (folderPath == null || folderPath.isEmpty()) ? "Not Selected" : folderPath);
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

        String lastId = "";
        String lastChip = "";
        for (UsbDevice device : usbManager.getDeviceList().values()) {
            String devPath = device.getDeviceName();
            String vid = String.format("%04x", device.getVendorId());
            String pid = String.format("%04x", device.getProductId());
            lastId = vid + ":" + pid;
            lastChip = identifyChipset(vid, pid);

            Shell.cmd("chmod 666 " + devPath).exec();
            log.append("Unlocked USB Node: ").append(devPath).append(" (").append(lastId).append(")\n");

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

        Shell.Result netIf = Shell.cmd("ip link show | grep -E 'wlan1|tun0|hci1'").exec();
        if (!netIf.getOut().isEmpty()) {
            for (String line : netIf.getOut()) log.append("🎉 ACTIVE: ").append(line.trim()).append("\n");
        } else {
            log.append("\n⚠️ Virtual interface (wlan1 / tun0) active nahi hua.\n\n");
            log.append(buildDiagnosticReport("DRIVER_NOT_FOUND", lastId, lastChip,
                    (folderPath == null || folderPath.isEmpty()) ? "Not Selected" : folderPath));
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
        return "Unknown USB Chipset (" + id + ")";
    }
}
