package vn.thcbot.antiscam.model;

/**
 * Anti-scam verdict severity levels defined in {@code docs/05-anti-scam.md §5}.
 */
public enum Severity {
    CLEAN,
    SUSPICIOUS,
    LIKELY_SCAM,
    SCAM
}
