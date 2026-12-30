package dev.tendrils.transfer;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The shared database, seen from one server. Every method is one transaction, runs on the
 * database thread, and is safe to repeat: after an error we can't know whether it was
 * committed. Every method except a claiming {@link #open} fails with {@link FencedException}
 * if another process has taken over this server's name.
 */
public interface Ledger {
    /** @param savedEpoch the newest world save this server ever reported
     *  @param rows every transfer that involves this server
     *  @param frozen frozen links, with the reason */
    record Opening(long savedEpoch, List<Row> rows, Map<String, String> frozen) {}

    /** @param incoming TAKEN transfers for this server
     *  @param finished DONE transfers this server hasn't forgotten yet
     *  @param inTransit amounts sent by this server that haven't arrived, per link */
    record Poll(List<Transfer> incoming, List<Row> finished, Map<String, Long> inTransit,
                Map<String, String> frozen) {}

    final class FencedException extends Exception {
        public FencedException(String message) {
            super(message);
        }
    }

    /** Claims the server's name if {@code claim}, otherwise checks that we still hold it. */
    Opening open(boolean claim) throws Exception;

    Poll poll() throws Exception;

    void prepare(Transfer t) throws Exception;

    /** Deletes transfers that are still PREPARED. */
    void cancel(Collection<UUID> ids) throws Exception;

    /** PREPARED to TAKEN. Does nothing to transfers that are already further along. */
    void taken(Collection<UUID> ids) throws Exception;

    /** TAKEN to DELIVERED, and on to DONE if both worlds have already saved. */
    void delivered(Collection<UUID> ids) throws Exception;

    /** This server's world file now contains exactly these IDs. */
    void saved(long epoch, Collection<UUID> ids) throws Exception;

    /** This server's world file no longer contains these DONE transfers. */
    void forgot(Collection<UUID> ids) throws Exception;

    void freeze(String link, String reason) throws Exception;

    /** The owner accepts whatever state a link is in. Everything unfinished on it becomes DONE. */
    void reset(String link) throws Exception;

    /** The owner accepts this server's world file as it is, for example after restoring a backup. */
    void acceptWorld(long epoch) throws Exception;
}
