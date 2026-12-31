package dev.yucktheslime.tradeofimmersion.security;

import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.Matcher;

/** Deterministic best-effort credential/PII detection; deliberately does not guess arbitrary private facts. */
public final class SensitiveText {
    public static final String MASK = "[REDACTED]";
    private static final List<Pattern> PATTERNS=List.of(
            Pattern.compile("(?is)-----BEGIN [A-Z0-9 ]{0,30}PRIVATE KEY-----.*?(?:-----END [A-Z0-9 ]{0,30}PRIVATE KEY-----|$)"),
            Pattern.compile("(?i)\\b(?:sk-(?:proj-|ant-)?[a-z0-9_-]{16,}|gh[pousr]_[a-z0-9]{20,}|github_pat_[a-z0-9_]{20,}|xox[baprs]-[a-z0-9-]{16,}|(?:AKIA|ASIA)[A-Z0-9]{16})\\b"),
            Pattern.compile("(?i)\\bBearer\\s+[a-z0-9._~+/-]{12,}={0,2}"),
            Pattern.compile("(?i)\\b[a-z0-9.!#$%&'*+/=?^_`{|}~-]{1,64}@[a-z0-9-]{1,63}(?:\\.[a-z0-9-]{1,63}){1,5}\\b"),
            Pattern.compile("(?<!\\d)\\d{3}-\\d{2}-\\d{4}(?!\\d)"),
            Pattern.compile("(?<!\\d)(?:\\+1[ .-]?)?(?:\\(\\d{3}\\)[ .-]?|\\d{3}[ .-])\\d{3}[ .-]\\d{4}(?!\\d)"),
            Pattern.compile("(?i)\\b(?:passphrase|seed phrase|recovery phrase)\\s*(?:[:=]|\\bis\\b)\\s*[^\\r\\n;]{1,512}"),
            Pattern.compile("(?i)\\b(?:password|passwd|passphrase|api[ _-]?key|access[ _-]?token|refresh[ _-]?token|secret[ _-]?key|kagrenac[ _-]?token|authorization|ssn|social security number|account number|routing number|card number|pin)\\s*(?:[:=]|\\bis\\b)\\s*(?:\"[^\"\\r\\n]{1,256}\"|'[^'\\r\\n]{1,256}'|[^\\s,;]{1,256})"));
    private static final Pattern CARD=Pattern.compile("(?<![\\d-])(?:\\d[ -]?){12,18}\\d(?![\\d-])");

    private SensitiveText() {}
    public static String redact(String text,List<String> configured) {
        if(text==null || text.isEmpty()) return text;
        String out=text;
        for(String secret:configured) if(secret!=null && secret.length()>=8 && !secret.isBlank()) out=out.replace(secret,MASK);
        Matcher m=CARD.matcher(out); StringBuilder cleaned=new StringBuilder();
        while(m.find()) m.appendReplacement(cleaned,Matcher.quoteReplacement(luhn(m.group())?MASK:m.group()));
        m.appendTail(cleaned);
        out=cleaned.toString();
        for(Pattern p:PATTERNS) out=p.matcher(out).replaceAll(MASK);
        return out;
    }
    public static boolean contains(String text,List<String> configured) {
        return text!=null&&!text.equals(redact(text,configured));
    }
    private static boolean luhn(String candidate) {
        String digits=candidate.replaceAll("[ -]","");
        if(digits.length()<13||digits.length()>19||digits.chars().distinct().count()<2) return false;
        int sum=0; boolean doubleDigit=false;
        for(int i=digits.length()-1;i>=0;i--){int n=digits.charAt(i)-'0';if(doubleDigit){n*=2;if(n>9)n-=9;}sum+=n;doubleDigit=!doubleDigit;}
        return sum%10==0;
    }
}
