package dev.tendrils.transfer;

import java.util.UUID;

/** One movement of one resource, exactly as it was agreed. Never changes after PREPARED. */
public record Transfer(UUID id, String link, String source, String dest, String resource, long amount) {
    public Transfer {
        if (amount <= 0) throw new IllegalArgumentException("amount must be positive: " + amount);
        if (source.equals(dest)) throw new IllegalArgumentException("source and dest are both " + source);
    }
}
