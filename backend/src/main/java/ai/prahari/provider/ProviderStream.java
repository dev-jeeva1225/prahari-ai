package ai.prahari.provider;

import tools.jackson.databind.node.ObjectNode;

/**
 * A pull-based stream of chat-completion chunks. Pulling is blocking, which is cheap on
 * virtual threads and keeps the code straightforward.
 */
public interface ProviderStream extends AutoCloseable {

    /** Next chunk, or null at the end of the stream. Throws {@link ProviderException} on upstream failure. */
    ObjectNode next();

    /** Usage reported in the final chunk, if the provider sent one. */
    Usage usage();

    @Override
    void close();
}
