package com.paygrid.webhook;

import com.paygrid.common.PayGridException;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;

/**
 * Guards against SSRF: a merchant controls the URL we call, so without checks they could point it at our own
 * database host, the cloud metadata service (169.254.169.254) or anything else on the private network.
 *
 * It is run when an endpoint is registered AND again before every delivery, because DNS can change in between.
 * (A determined attacker can still race DNS between the check and the connection; a production setup also pins the
 * resolved address or sends calls through an egress proxy. See the ADR.)
 */
@Component
public class TargetUrlValidator {

    private final WebhookProperties props;

    public TargetUrlValidator(WebhookProperties props) {
        this.props = props;
    }

    public void validate(String url) {
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            throw invalid("not a valid URL");
        }
        String scheme = uri.getScheme();
        boolean https = "https".equalsIgnoreCase(scheme);
        boolean http = "http".equalsIgnoreCase(scheme);
        if (!(https || (http && props.allowPrivateTargets()))) {
            throw invalid("the URL must start with https://");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw invalid("the URL has no host");
        }
        if (uri.getUserInfo() != null) {
            throw invalid("credentials inside the URL are not allowed");
        }
        if (props.allowPrivateTargets()) {
            return;
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw invalid("the host cannot be resolved");
        }
        for (InetAddress address : addresses) {
            if (isInternal(address)) {
                throw invalid("the URL points to a private or internal address");
            }
        }
    }

    static boolean isInternal(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress()
                || a.isSiteLocalAddress() || a.isMulticastAddress()) {
            return true;
        }
        byte[] b = a.getAddress();
        if (a instanceof Inet6Address) {
            return (b[0] & 0xfe) == 0xfc;                       // fc00::/7 unique local addresses
        }
        if (a instanceof Inet4Address) {
            return (b[0] & 0xff) == 100 && (b[1] & 0xc0) == 0x40; // 100.64.0.0/10 carrier-grade NAT
        }
        return false;
    }

    private static PayGridException invalid(String why) {
        return PayGridException.badRequest("INVALID_WEBHOOK_URL", "Invalid webhook URL: " + why);
    }
}
