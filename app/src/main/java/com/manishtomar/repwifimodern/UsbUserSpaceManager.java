package com.manishtomar.repwifimodern;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbManager;
import com.topjohnwu.superuser.Shell;
import java.io.File;
import java.util.HashMap;

public class UsbUserSpaceManager {

    public static final String ACTION_USB_PERMISSION = "com.manishtomar.repwifimodern.USB_PERMISSION";

    public static String inspectAndPrepareUsb(Context context) {
        UsbManager usbManager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        if (usbManager == null) return "USB Host service not supported on this device.";

        HashMap<String, UsbDevice> deviceList = usbManager.getDeviceList();
        if (deviceList.isEmpty()) {
            return "No USB OTG Adapter detected! Check OTG cable & power.";
        }

        StringBuilder sb = new StringBuilder("=== Android USB Host OTG Devices ===\n");
        for (UsbDevice device : deviceList.values()) {
            String vid = String.format("%04x", device.getVendorId());
            String pid = String.format("%04x", device.getProductId());
            sb.append("Device: ").append(device.getDeviceName()).append("\n")
              .append("VID:PID -> ").append(vid).append(":").append(pid).append("\n")
              .append("Chipset Hint -> ").append(identifyChipset(vid, pid)).append("\n");

            if (!usbManager.hasPermission(device)) {
                PendingIntent pi = PendingIntent.getBroadcast(
                        context, 0, new Intent(ACTION_USB_PERMISSION), PendingIntent.FLAG_IMMUTABLE);
                usbManager.requestPermission(device, pi);
                sb.append("Status -> Requested USB Permission (Tap Allow on popup)\n\n");
            } else {
                UsbDeviceConnection conn = usbManager.openDevice(device);
                if (conn != null) {
                    int fd = conn.getFileDescriptor();
                    sb.append("Status -> Connected! Native FD: ").append(fd).append("\n\n");
                    conn.close();
                }
            }
        }
        return sb.toString();
    }

    public static String runUserSpaceDrivers(Context context, String folderPath) {
        UsbManager usbManager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        if (usbManager == null || usbManager.getDeviceList().isEmpty()) {
            return "Plug in your USB Wi-Fi/BT adapter first!";
        }

        if (folderPath == null || folderPath.trim().isEmpty()) {
            return "First tap 'Pick Driver Folder' and select the folder containing user-space binaries/firmware.";
        }

        File dir = new File(folderPath);
        if (!dir.exists() || !dir.isDirectory()) {
            return "Invalid folder: " + folderPath;
        }

        StringBuilder log = new StringBuilder("=== Starting User-Space USB Mode ===\n");
        String binDir = "/data/local/tmp/repwifi_us";
        Shell.cmd("mkdir -p " + binDir).exec();

        // Copy binaries, .so libraries, and .bin/.fw firmware from selected folder
        File[] files = dir.listFiles();
        int copiedCount = 0;
        if (files != null) {
            for (File f : files) {
                if (f.isFile()) {
                    Shell.cmd("cp \"" + f.getAbsolutePath() + "\" " + binDir + "/").exec();
                    Shell.cmd("chmod 755 " + binDir + "/\"" + f.getName() + "\"").exec();
                    copiedCount++;
                }
            }
        }
        log.append("Prepared ").append(copiedCount).append(" driver/firmware files in ").append(binDir).append("\n");

        // Ensure TUN device exists for user-space network interface
        Shell.cmd("mkdir -p /dev/net; [ ! -c /dev/net/tun ] && mknod /dev/net/tun c 10 200; chmod 666 /dev/net/tun").exec();

        for (UsbDevice device : usbManager.getDeviceList().values()) {
            String devPath = device.getDeviceName(); // e.g. /dev/bus/usb/001/002
            String vid = String.format("%04x", device.getVendorId());
            String pid = String.format("%04x", device.getProductId());
            Shell.cmd("chmod 666 " + devPath).exec();
            log.append("Unlocked USB Node: ").append(devPath).append(" (").append(vid).append(":").append(pid).append(")\n");

            // Execute any user-space driver binary placed in the folder (e.g. rtl8812au_us, ath9k_us, bt_us)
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

        log.append("\nChecking if virtual interface (wlan1 / tun0) came up...\n");
        Shell.Result netIf = Shell.cmd("ip link show | grep -E 'wlan1|tun0|hci1'").exec();
        if (!netIf.getOut().isEmpty()) {
            for (String line : netIf.getOut()) log.append("ACTIVE: ").append(line.trim()).append("\n");
        } else {
            log.append("No virtual interface yet. Ensure compiled ARM64 user-space binary is inside the selected folder.\n");
        }
        return log.toString();
    }

    private static String identifyChipset(String vid, String pid) {
        String id = vid + ":" + pid;
        if (id.startsWith("0bda:8812") || id.startsWith("0bda:881a")) return "Realtek RTL8812AU (User-Space Supported)";
        if (id.startsWith("0bda:8813")) return "Realtek RTL8814AU (User-Space Supported)";
        if (id.startsWith("0bda:8179") || id.startsWith("0bda:f179")) return "Realtek RTL8188EUS";
        if (id.startsWith("0cf3:9271")) return "Atheros AR9271 (User-Space Supported)";
        if (id.startsWith("148f:5370") || id.startsWith("148f:3070")) return "Ralink RT5370/RT3070";
        if (id.startsWith("0a12:0001")) return "CSR 4.0 USB Bluetooth";
        return "Generic USB Device (" + id + ")";
    }
}
