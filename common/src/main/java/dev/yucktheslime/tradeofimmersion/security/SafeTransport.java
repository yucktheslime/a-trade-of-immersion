package dev.yucktheslime.tradeofimmersion.security;

import java.net.InetAddress;
import java.net.URI;
import java.util.Locale;

/** Refuse credential-bearing URLs and public plaintext endpoints. Local direct LAN services remain supported. */
public final class SafeTransport {
    private SafeTransport(){}
    public static URI checked(String raw) {
        URI u;
        try {u=URI.create(raw.trim());}
        catch(RuntimeException e){throw new IllegalArgumentException("Invalid AI service URL");}
        String scheme=u.getScheme(), host=u.getHost();
        if(host==null||u.getUserInfo()!=null||u.getFragment()!=null||scheme==null||!(scheme.equalsIgnoreCase("https")||scheme.equalsIgnoreCase("http")))
            throw new IllegalArgumentException("AI service URL must use HTTP(S) without embedded credentials or fragments");
        if (u.getRawQuery()!=null && u.getRawQuery().matches("(?i).*(?:^|&)(?:key|api_key|token|access_token|password|secret|authorization)=.*"))
            throw new IllegalArgumentException("Credentials must not appear in AI endpoint queries");
        if(scheme.equalsIgnoreCase("http")&&!local(host)) throw new IllegalArgumentException("Public AI service URLs require HTTPS");
        return u;
    }
    public static boolean local(String host) {
        if(host==null)return false;
        host=host.toLowerCase(Locale.ROOT);
        if(host.equals("localhost"))return true;
        String allowed=System.getenv("TOI_TRUSTED_HTTP_HOSTS");
        if(allowed!=null && java.util.Arrays.stream(allowed.split(",")).map(String::trim).anyMatch(host::equalsIgnoreCase))return true;
        // Only parse literal addresses; never resolve a hostname to classify it as local.
        if(!host.matches("[0-9.]+") && !(host.contains(":")&&host.matches("\\[?[0-9a-f:]+\\]?")))return false;
        try {
            InetAddress a=InetAddress.getByName(host);
            byte[] b=a.getAddress();
            return a.isLoopbackAddress()||a.isSiteLocalAddress()||a.isLinkLocalAddress()
                    ||b.length==4&&(b[0]&255)==100&&(b[1]&255)>=64&&(b[1]&255)<=127
                    ||b.length==16&&(b[0]&254)==252;
        }catch(Exception ignored){return false;}
    }
    public static String origin(String raw) {
        try {
            URI u=URI.create(raw.trim());
            if(u.getScheme()==null||u.getHost()==null)return "(invalid URL)";
            return new URI(u.getScheme(),null,u.getHost(),u.getPort(),null,null,null).toString();
        }catch(Exception ignored){return "(invalid URL)";}
    }
}
