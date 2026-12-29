package io.framework.api.app;

import java.util.Optional;
import java.util.UUID;

/** Reads current trusted App ownership metadata. */
public interface CallerAppLookup {
    Optional<CallerApp> find(UUID appNodeId);
}
