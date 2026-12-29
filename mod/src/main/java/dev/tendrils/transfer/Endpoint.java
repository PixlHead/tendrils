package dev.tendrils.transfer;

/**
 * Where a link's resources come from or go to on this server. Always called on the main thread.
 *
 * The change must live in the same file as the {@link WorldLedger}, so that a crash
 * rolls back both or neither.
 */
public interface Endpoint {
    /** Removes the resource. False means it isn't available, and nothing changed. */
    boolean take(Transfer t);

    /** Adds the resource. False means there's no room yet: nothing changed, and it's tried again later. */
    boolean deliver(Transfer t);

    /** Repeats a take that a crash undid. False means that's impossible, and the link freezes. */
    boolean retake(Transfer t);

    /** Repeats a delivery that a crash undid. It had room before, so it must fit even if that overfills. */
    boolean redeliver(Transfer t);
}
