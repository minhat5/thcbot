package vn.thcbot.antiscam.domain;

import com.google.common.net.InternetDomainName;
import vn.thcbot.antiscam.model.ExtractedUrl;

import java.net.IDN;
import java.net.URI;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Normalizes obfuscated text and extracts domains/URLs including masked markdown links and schemeless URLs.
 */
public final class UrlExtractor {
    private static final Pattern ZERO_WIDTH_PATTERN = Pattern.compile("[\\u200B-\\u200D\\u2060\\uFEFF]");
    private static final Pattern MARKDOWN_LINK_PATTERN =
            Pattern.compile("\\[([^\\]]{1,200})]\\(<?(https?://[^\\s)>]+)>?\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern SCHEME_URL_PATTERN =
            Pattern.compile("(?i)(?:https?://)([a-z0-9.-]+\\.[a-z]{2,}|xn--[a-z0-9.-]+)(?::\\d+)?(?:/[^\\s<>)\"']*)?");
    private static final Pattern SCHEMELESS_URL_PATTERN =
            Pattern.compile("(?i)(?<![a-z0-9@._-])((?:[a-z0-9-]+\\.)+(?:com|net|org|gg|xyz|io|ru|me|co|info|gift|app|club|top|online|site|store|vip|tk|ml|ga|cf|gq|ly|link|click|shop|live|cc|su|pw|pro|dev|uk|de|fr|vn)(?:/[^\\s<>()\\[\\]\"']*)?)");
    private static final Pattern DOMAIN_LIKE_TEXT_PATTERN =
            Pattern.compile("(?i)(?:https?://)?([a-z0-9-]+(?:\\.[a-z0-9-]+)+)");

    private static final Map<Character, Character> HOMOGLYPHS = Map.ofEntries(
            Map.entry('а', 'a'), Map.entry('А', 'a'),
            Map.entry('е', 'e'), Map.entry('Е', 'e'),
            Map.entry('о', 'o'), Map.entry('О', 'o'),
            Map.entry('с', 'c'), Map.entry('С', 'c'),
            Map.entry('р', 'p'), Map.entry('Р', 'p'),
            Map.entry('х', 'x'), Map.entry('Х', 'x'),
            Map.entry('у', 'y'), Map.entry('У', 'y'),
            Map.entry('і', 'i'), Map.entry('І', 'i'),
            Map.entry('ӏ', 'l'), Map.entry('ı', 'i'),
            Map.entry('ѕ', 's'), Map.entry('ј', 'j'),
            Map.entry('ԁ', 'd'), Map.entry('ɡ', 'g')
    );

    private UrlExtractor() {
    }

    /**
     * Normalizes text for keyword, homoglyph, and fingerprint matching:
     * NFKC, zero-width stripping, Cyrillic homoglyph replacement, and lowercase.
     */
    public static String normalizeText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String stripped = ZERO_WIDTH_PATTERN.matcher(raw).replaceAll("");
        String nfkc = Normalizer.normalize(stripped, Normalizer.Form.NFKC);
        StringBuilder sb = new StringBuilder(nfkc.length());
        for (int i = 0; i < nfkc.length(); i++) {
            char c = nfkc.charAt(i);
            Character mapped = HOMOGLYPHS.get(c);
            sb.append(mapped != null ? mapped : Character.toLowerCase(c));
        }
        return sb.toString();
    }

    /**
     * Replaces common visual substitutions ({@code 0->o}, {@code 1->i}, {@code rn->m}, {@code cl->d}) for lookalike brand checks.
     */
    public static String skeletonForLookalike(String domain) {
        String base = normalizeText(domain);
        return base.replace('0', 'o')
                .replace('1', 'i')
                .replace("rn", "m")
                .replace("cl", "d")
                .replace("vv", "w");
    }

    /**
     * Extracts all URLs (markdown links, scheme URLs, and schemeless URLs) from raw text.
     */
    public static List<ExtractedUrl> extract(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return List.of();
        }
        String cleaned = ZERO_WIDTH_PATTERN.matcher(rawText).replaceAll("");
        Map<String, ExtractedUrl> byRaw = new LinkedHashMap<>();

        // 1. Markdown links [display](url)
        Matcher md = MARKDOWN_LINK_PATTERN.matcher(cleaned);
        while (md.find()) {
            String displayText = md.group(1).trim();
            String url = trimTrailingPunctuation(md.group(2));
            String fullHost = extractHost(url);
            String domain = normalizeDomain(fullHost);
            if (!domain.isEmpty()) {
                Optional<String> masked = extractDisplayDomainIfDifferent(displayText, domain);
                byRaw.putIfAbsent(url, new ExtractedUrl(url, domain, fullHost, true, masked));
            }
        }

        // 2. Standard http/https URLs
        Matcher schemeMatcher = SCHEME_URL_PATTERN.matcher(cleaned);
        while (schemeMatcher.find()) {
            String url = trimTrailingPunctuation(schemeMatcher.group(0));
            String fullHost = extractHost(url);
            String domain = normalizeDomain(fullHost);
            if (!domain.isEmpty()) {
                byRaw.putIfAbsent(url, new ExtractedUrl(url, domain, fullHost, true, Optional.empty()));
            }
        }

        // 3. Schemeless URLs (e.g., discord-gift.com/nitro), excluding already-parsed markdown and scheme URLs
        String withoutKnownUrls = MARKDOWN_LINK_PATTERN.matcher(cleaned).replaceAll(" ");
        withoutKnownUrls = SCHEME_URL_PATTERN.matcher(withoutKnownUrls).replaceAll(" ");
        Matcher bareMatcher = SCHEMELESS_URL_PATTERN.matcher(withoutKnownUrls);
        while (bareMatcher.find()) {
            String rawBare = trimTrailingPunctuation(bareMatcher.group(1));
            String fullHost = extractHost("https://" + rawBare);
            String domain = normalizeDomain(fullHost);
            if (!domain.isEmpty()) {
                byRaw.putIfAbsent(rawBare, new ExtractedUrl(rawBare, domain, fullHost, false, Optional.empty()));
            }
        }

        return List.copyOf(byRaw.values());
    }

    /**
     * Normalizes a host to lowercase eTLD+1 registrable domain (stripping {@code www.} and decoding punycode).
     */
    public static String normalizeDomain(String host) {
        if (host == null || host.isBlank()) {
            return "";
        }
        String h = host.toLowerCase(Locale.ROOT).trim();
        while (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        if (h.startsWith("www.")) {
            h = h.substring(4);
        }
        if (h.isEmpty()) {
            return "";
        }
        try {
            // Decode punycode (xn--...) then map any homoglyphs in unicode labels
            String unicode = IDN.toUnicode(h, IDN.ALLOW_UNASSIGNED);
            String normalizedUnicode = normalizeText(unicode);
            // Try PSL eTLD+1 on ASCII form first, then unicode
            String ascii = toAsciiSafe(normalizedUnicode);
            if (InternetDomainName.isValid(ascii)) {
                InternetDomainName idn = InternetDomainName.from(ascii);
                if (idn.isUnderPublicSuffix() || idn.isTopPrivateDomain()) {
                    String topAscii = idn.topPrivateDomain().toString();
                    return normalizeText(IDN.toUnicode(topAscii));
                }
            }
            return normalizedUnicode;
        } catch (Exception e) {
            return normalizeText(h);
        }
    }

    /**
     * Defangs URLs inside a snippet so mod-log previews are not clickable.
     */
    public static String defangText(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String result = text.replaceAll("(?i)https://", "hxxps://")
                .replaceAll("(?i)http://", "hxxp://");
        // Insert [.] before common TLDs / domain dots
        result = result.replaceAll("(?i)([a-z0-9-])\\.([a-z]{2,})", "$1[.]$2");
        return result;
    }

    public static int levenshtein(String a, String b) {
        int n = a.length();
        int m = b.length();
        if (n == 0) {
            return m;
        }
        if (m == 0) {
            return n;
        }
        int[] prev = new int[m + 1];
        int[] curr = new int[m + 1];
        for (int j = 0; j <= m; j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= n; i++) {
            curr[0] = i;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= m; j++) {
                int cost = (ca == b.charAt(j - 1)) ? 0 : 1;
                curr[j] = Math.min(
                        Math.min(curr[j - 1] + 1, prev[j] + 1),
                        prev[j - 1] + cost
                );
            }
            int[] tmp = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[m];
    }

    private static Optional<String> extractDisplayDomainIfDifferent(String displayText, String actualDomain) {
        Matcher m = DOMAIN_LIKE_TEXT_PATTERN.matcher(ZERO_WIDTH_PATTERN.matcher(displayText).replaceAll(""));
        if (m.find()) {
            String displayDomain = normalizeDomain(m.group(1));
            if (!displayDomain.isEmpty() && displayDomain.contains(".") && !displayDomain.equals(actualDomain)) {
                return Optional.of(displayDomain);
            }
        }
        return Optional.empty();
    }

    private static String extractHost(String url) {
        try {
            URI uri = URI.create(url);
            if (uri.getHost() != null) {
                return uri.getHost().toLowerCase(Locale.ROOT);
            }
        } catch (IllegalArgumentException ignored) {
        }
        // Fallback manual parse when URI contains unescaped chars
        String withoutScheme = url.replaceFirst("(?i)^https?://", "");
        int slash = withoutScheme.indexOf('/');
        String authority = slash >= 0 ? withoutScheme.substring(0, slash) : withoutScheme;
        int at = authority.lastIndexOf('@');
        if (at >= 0) {
            authority = authority.substring(at + 1);
        }
        int colon = authority.indexOf(':');
        if (colon >= 0) {
            authority = authority.substring(0, colon);
        }
        return authority.toLowerCase(Locale.ROOT);
    }

    private static String toAsciiSafe(String host) {
        try {
            return IDN.toASCII(host);
        } catch (Exception e) {
            return host;
        }
    }

    private static String trimTrailingPunctuation(String s) {
        int end = s.length();
        while (end > 0) {
            char c = s.charAt(end - 1);
            if (c == '.' || c == ',' || c == '!' || c == '?' || c == ')' || c == ']' || c == '>' || c == '"' || c == '\'') {
                end--;
            } else {
                break;
            }
        }
        return s.substring(0, end);
    }
}
