package org.sawiq.collins.domain.media;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;

/**
 * Classifies IP addresses as publicly routable or not.
 *
 * <p>Used both for literal hosts in URLs and, on the client, for addresses a host name resolved to.
 * Nothing here performs DNS lookups.
 */
public final class IpLiterals {

    private IpLiterals() {
    }

    /** True for dotted forms whose labels are all numeric-looking, including hex or octal tricks like {@code 0x7f.1}. */
    static boolean looksLikeIpv4(String host) {
        String[] labels = host.split("\\.", -1);
        for (String label : labels) {
            if (label.isEmpty() || !label.chars().allMatch(c -> Character.isDigit(c) || c == 'x' || c == 'X'
                    || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F'))) {
                return false;
            }
        }
        return Character.isDigit(labels[labels.length - 1].charAt(0));
    }

    /** Only canonical dotted-decimal IPv4 outside reserved ranges counts as public; ambiguous forms do not. */
    static boolean isPublicIpv4(String host) {
        byte[] bytes = parseCanonicalIpv4(host);
        return bytes != null && isPublicIpv4(bytes);
    }

    static boolean isPublicIpv6(String host) {
        try {
            InetAddress address = InetAddress.getByName(host);
            return address instanceof Inet6Address && isPublicAddress(address);
        } catch (UnknownHostException | SecurityException e) {
            return false;
        }
    }

    public static boolean isPublicAddress(InetAddress address) {
        if (address instanceof Inet4Address) {
            return isPublicIpv4(address.getAddress());
        }
        if (address instanceof Inet6Address v6) {
            return isPublicIpv6(v6.getAddress());
        }
        return false;
    }

    private static byte[] parseCanonicalIpv4(String host) {
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4) {
            return null;
        }
        byte[] bytes = new byte[4];
        for (int i = 0; i < 4; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.length() > 3 || (part.length() > 1 && part.charAt(0) == '0')
                    || !part.chars().allMatch(Character::isDigit)) {
                return null;
            }
            int value = Integer.parseInt(part);
            if (value > 255) {
                return null;
            }
            bytes[i] = (byte) value;
        }
        return bytes;
    }

    private static boolean isPublicIpv4(byte[] b) {
        int a0 = b[0] & 0xff;
        int a1 = b[1] & 0xff;
        int a2 = b[2] & 0xff;
        return !(a0 == 0
                || a0 == 10
                || a0 == 127
                || (a0 == 100 && a1 >= 64 && a1 <= 127)
                || (a0 == 169 && a1 == 254)
                || (a0 == 172 && a1 >= 16 && a1 <= 31)
                || (a0 == 192 && a1 == 0 && (a2 == 0 || a2 == 2))
                || (a0 == 192 && a1 == 168)
                || (a0 == 198 && (a1 == 18 || a1 == 19))
                || (a0 == 198 && a1 == 51 && a2 == 100)
                || (a0 == 203 && a1 == 0 && a2 == 113)
                || a0 >= 224);
    }

    private static boolean isPublicIpv6(byte[] b) {
        boolean allZeroPrefix = true;
        for (int i = 0; i < 10; i++) {
            allZeroPrefix &= b[i] == 0;
        }
        if (allZeroPrefix && (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff) {
            return isPublicIpv4(new byte[] {b[12], b[13], b[14], b[15]});
        }
        if (allZeroPrefix && b[10] == 0 && b[11] == 0) {
            // ::, ::1 and the deprecated IPv4-compatible block.
            return false;
        }
        int first = b[0] & 0xff;
        int second = b[1] & 0xff;
        if ((first & 0xfe) == 0xfc) {
            return false; // fc00::/7 unique local
        }
        if (first == 0xfe && (second & 0xc0) == 0x80) {
            return false; // fe80::/10 link local
        }
        if (first == 0xff) {
            return false; // multicast
        }
        if (first == 0x20 && second == 0x01 && (b[2] & 0xff) == 0x0d && (b[3] & 0xff) == 0xb8) {
            return false; // 2001:db8::/32 documentation
        }
        if (first == 0x00 && second == 0x64 && (b[2] & 0xff) == 0xff && (b[3] & 0xff) == 0x9b) {
            return isPublicIpv4(new byte[] {b[12], b[13], b[14], b[15]}); // NAT64 well-known prefix
        }
        return true;
    }
}
