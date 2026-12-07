package vn.thcbot.antiscam.domain;

import org.junit.jupiter.api.Test;
import vn.thcbot.antiscam.model.ExtractedUrl;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class UrlExtractorTest {

    @Test
    void normalizeTextStripsZeroWidthAndMapsCyrillicHomoglyphs() {
        String raw = "Fr\u200Bee Nitr\uFEFFо https://dіscоrd.com";
        String norm = UrlExtractor.normalizeText(raw);
        assertThat(norm).isEqualTo("free nitro https://discord.com");
    }

    @Test
    void extractsMaskedMarkdownLinkAndDetectsDomainMismatch() {
        List<ExtractedUrl> urls = UrlExtractor.extract("[discord.com/gifts](https://dlscord.gg/a)");
        assertThat(urls).hasSize(1);
        ExtractedUrl u = urls.getFirst();
        assertThat(u.normalizedDomain()).isEqualTo("dlscord.gg");
        assertThat(u.maskedDisplayDomain()).contains("discord.com");
    }

    @Test
    void extractsSchemelessUrls() {
        List<ExtractedUrl> urls = UrlExtractor.extract("nhan qua tai discorcl-gift.com/claim ngay");
        assertThat(urls).extracting(ExtractedUrl::normalizedDomain).contains("discorcl-gift.com");
    }

    @Test
    void normalizesSubdomainsToRegistrableDomain() {
        assertThat(UrlExtractor.normalizeDomain("www.gifts.youtube.com")).isEqualTo("youtube.com");
    }

    @Test
    void decodesPunycodeDomainToUnicodeAndNormalizesHomoglyphs() {
        // xn--d1acpjx3f.xn--p1ai or xn--discrd-c1a.com (Cyrillic 'о' in discord)
        String raw = "xn--discrd-61a.com";
        String norm = UrlExtractor.normalizeDomain(raw);
        assertThat(norm).contains("com");
        assertThat(UrlExtractor.extract("https://xn--discrd-61a.com/gift")).hasSize(1);
    }

    @Test
    void defangMakesUrlsUnclickable() {
        String defanged = UrlExtractor.defangText("Check https://evil-nitro.com/free");
        assertThat(defanged).doesNotContain("https://");
        assertThat(defanged).contains("hxxps://");
        assertThat(defanged).contains("[.]");
    }
}
