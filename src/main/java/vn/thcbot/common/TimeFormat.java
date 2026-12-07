package vn.thcbot.common;

import java.time.Duration;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Duration formatting and parsing utilities for track playback and YAML config values.
 */
public final class TimeFormat {
    private static final Pattern CONFIG_DURATION_PATTERN =
            Pattern.compile("^\\s*(\\d+)\\s*(ms|s|m|h|d)\\s*$", Pattern.CASE_INSENSITIVE);

    private TimeFormat() {
    }

    /**
     * Formats track milliseconds to {@code mm:ss}, {@code hh:mm:ss}, or {@code LIVE}.
     */
    public static String formatDuration(long millis) {
        if (millis == Long.MAX_VALUE || millis < 0) {
            return "LIVE";
        }
        long totalSeconds = millis / 1000;
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        if (hours > 0) {
            return String.format("%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format("%02d:%02d", minutes, seconds);
    }

    /**
     * Formats a {@link Duration} concisely in Vietnamese for user messages.
     */
    public static String formatHuman(Duration duration) {
        long seconds = Math.max(0, duration.toSeconds());
        if (seconds < 60) {
            return seconds + " giây";
        }
        long minutes = seconds / 60;
        if (minutes < 60) {
            long remSec = seconds % 60;
            return remSec == 0 ? minutes + " phút" : minutes + " phút " + remSec + " giây";
        }
        long hours = minutes / 60;
        long remMin = minutes % 60;
        if (hours < 24) {
            return remMin == 0 ? hours + " giờ" : hours + " giờ " + remMin + " phút";
        }
        long days = hours / 24;
        long remHours = hours % 24;
        return remHours == 0 ? days + " ngày" : days + " ngày " + remHours + " giờ";
    }

    /**
     * Parses seek timestamps such as {@code 90}, {@code 1:30}, or {@code 1:02:03} into milliseconds.
     */
    public static Optional<Long> parseTimestampMillis(String input) {
        if (input == null || input.isBlank()) {
            return Optional.empty();
        }
        String trimmed = input.trim();
        String[] parts = trimmed.split(":");
        try {
            long totalSeconds = switch (parts.length) {
                case 1 -> Long.parseLong(parts[0]);
                case 2 -> {
                    long m = Long.parseLong(parts[0]);
                    long s = Long.parseLong(parts[1]);
                    if (m < 0 || s < 0 || s >= 60) {
                        yield -1;
                    }
                    yield m * 60 + s;
                }
                case 3 -> {
                    long h = Long.parseLong(parts[0]);
                    long m = Long.parseLong(parts[1]);
                    long s = Long.parseLong(parts[2]);
                    if (h < 0 || m < 0 || m >= 60 || s < 0 || s >= 60) {
                        yield -1;
                    }
                    yield h * 3600 + m * 60 + s;
                }
                default -> -1;
            };
            if (totalSeconds < 0) {
                return Optional.empty();
            }
            return Optional.of(totalSeconds * 1000L);
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /**
     * Parses YAML duration literals such as {@code 30s}, {@code 3m}, {@code 6h}, {@code 7d}, or plain seconds.
     */
    public static Duration parseConfigDuration(String input) {
        if (input == null || input.isBlank()) {
            throw new IllegalArgumentException("Duration string cannot be blank");
        }
        Matcher matcher = CONFIG_DURATION_PATTERN.matcher(input);
        if (!matcher.matches()) {
            // Allow plain integer seconds if provided
            try {
                return Duration.ofSeconds(Long.parseLong(input.trim()));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid duration format: " + input);
            }
        }
        long amount = Long.parseLong(matcher.group(1));
        String unit = matcher.group(2).toLowerCase();
        return switch (unit) {
            case "ms" -> Duration.ofMillis(amount);
            case "s" -> Duration.ofSeconds(amount);
            case "m" -> Duration.ofMinutes(amount);
            case "h" -> Duration.ofHours(amount);
            case "d" -> Duration.ofDays(amount);
            default -> throw new IllegalArgumentException("Unsupported duration unit: " + unit);
        };
    }

    /**
     * Renders a compact Unicode progress bar for the Now Playing embed.
     */
    public static String progressBar(long positionMs, long durationMs, int length) {
        if (durationMs <= 0 || durationMs == Long.MAX_VALUE) {
            return "🔴 LIVE";
        }
        double ratio = Math.min(1.0, Math.max(0.0, (double) positionMs / durationMs));
        int marker = (int) Math.round(ratio * (length - 1));
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(i == marker ? "🔘" : "▬");
        }
        return sb.toString();
    }
}
