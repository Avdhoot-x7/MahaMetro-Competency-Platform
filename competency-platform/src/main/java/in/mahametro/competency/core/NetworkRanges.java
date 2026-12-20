package in.mahametro.competency.core;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

/**
 * Checks whether an IP address falls inside a list of office networks such as
 * "10.20.0.0/16, 192.168.5.0/24, 172.16.1.7". Used to lock a test to approved office networks.
 * Only literal addresses are accepted (no host names), so no DNS look-up ever happens.
 */
public final class NetworkRanges {

    private NetworkRanges() {
    }

    /** True when the list is blank (no lock) or the address is inside one of the networks. */
    public static boolean allows(String rangeList, String ip) {
        if (rangeList == null || rangeList.isBlank()) return true;
        byte[] addr = parseLiteral(ip);
        if (addr == null) return false;
        for (String rule : split(rangeList)) {
            if (matches(rule, addr)) return true;
        }
        return false;
    }

    /** Returns a plain-English problem with the list, or null when every entry is valid. */
    public static String validate(String rangeList) {
        if (rangeList == null || rangeList.isBlank()) return null;
        if (rangeList.length() > 500) return "The network list is too long (500 characters at most).";
        for (String rule : split(rangeList)) {
            String[] parts = rule.split("/", -1);
            if (parts.length > 2) return "\"" + rule + "\" is not a valid network.";
            byte[] base = parseLiteral(parts[0]);
            if (base == null) return "\"" + rule + "\" is not a valid IP address or network.";
            if (parts.length == 2) {
                int bits;
                try {
                    bits = Integer.parseInt(parts[1].trim());
                } catch (NumberFormatException e) {
                    return "\"" + rule + "\" has an invalid network size.";
                }
                if (bits < 8 || bits > base.length * 8) {
                    return "\"" + rule + "\" is too wide or invalid (use /8 to /" + (base.length * 8) + ").";
                }
            }
        }
        return null;
    }

    private static List<String> split(String rangeList) {
        List<String> out = new ArrayList<>();
        for (String s : rangeList.split("[,;\\s]+")) {
            if (!s.isBlank()) out.add(s.trim());
        }
        return out;
    }

    private static boolean matches(String rule, byte[] addr) {
        String[] parts = rule.split("/", 2);
        byte[] base = parseLiteral(parts[0]);
        if (base == null || base.length != addr.length) return false;
        int bits = base.length * 8;
        if (parts.length == 2) {
            try {
                bits = Integer.parseInt(parts[1].trim());
            } catch (NumberFormatException e) {
                return false;
            }
        }
        if (bits < 0 || bits > base.length * 8) return false;
        int full = bits / 8;
        for (int i = 0; i < full; i++) {
            if (base[i] != addr[i]) return false;
        }
        int rem = bits % 8;
        if (rem == 0) return true;
        int mask = (0xFF << (8 - rem)) & 0xFF;
        return (base[full] & mask) == (addr[full] & mask);
    }

    /** Parses a literal IPv4/IPv6 address without any DNS look-up; returns null if it is not one. */
    static byte[] parseLiteral(String ip) {
        if (ip == null) return null;
        String s = ip.trim();
        if (s.startsWith("[") && s.endsWith("]")) s = s.substring(1, s.length() - 1);
        int zone = s.indexOf('%');
        if (zone >= 0) s = s.substring(0, zone);
        if (s.isEmpty()) return null;
        boolean v4 = s.matches("\\d{1,3}(\\.\\d{1,3}){3}");
        boolean v6 = s.contains(":") && s.matches("[0-9A-Fa-f:.]+");
        if (!v4 && !v6) return null;
        if (v4) {
            for (String octet : s.split("\\.")) {
                if (Integer.parseInt(octet) > 255) return null;
            }
        }
        try {
            byte[] b = InetAddress.getByName(s).getAddress();
            // Treat IPv4-mapped IPv6 (::ffff:a.b.c.d) as plain IPv4.
            if (b.length == 16) {
                boolean mapped = true;
                for (int i = 0; i < 10; i++) if (b[i] != 0) { mapped = false; break; }
                if (mapped && b[10] == (byte) 0xFF && b[11] == (byte) 0xFF) {
                    return new byte[] {b[12], b[13], b[14], b[15]};
                }
            }
            return b;
        } catch (UnknownHostException e) {
            return null;
        }
    }
}
