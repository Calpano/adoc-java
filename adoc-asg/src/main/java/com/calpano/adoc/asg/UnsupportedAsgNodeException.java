package com.calpano.adoc.asg;

/**
 * Thrown when a node has no official ASG serialisation.
 *
 * <p>Failing loudly is deliberate. The draft schema defines no shape for comments, includes,
 * conditionals, passthrough blocks or tables — those must be resolved away by the processing phase
 * or are genuinely unsettled in the specification. Emitting a placeholder would turn a
 * specification gap into a silently wrong graph; throwing turns it into a visible error.
 */
public class UnsupportedAsgNodeException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public UnsupportedAsgNodeException(String message) {
        super(message);
    }
}
