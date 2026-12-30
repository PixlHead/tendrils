package dev.tendrils.transfer;

/** A transfer as the database sees it. "saved" means that server's world file contains the ID. */
public record Row(Transfer transfer, TransferState state, boolean sourceSaved, boolean destSaved) {
}
