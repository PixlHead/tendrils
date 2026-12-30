package dev.tendrils.transfer;

/** The life of a transfer. The order matters: a transfer only ever moves forward. */
public enum TransferState {
    /** Written down, but nothing has moved. */
    PREPARED,
    /** The source has given up the resource. It's in transit. */
    TAKEN,
    /** The destination has received it. */
    DELIVERED,
    /** Both worlds have saved with it, so no crash can undo it. */
    DONE
}
