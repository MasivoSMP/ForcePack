package com.convallyria.forcepack.velocity.config;

import com.electronwill.nightconfig.toml.TomlParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VelocityConfigTest {
    private VelocityConfig action(String options) {
        return new VelocityConfig(new TomlParser().parse("[global-pack.actions.SUCCESSFUL]\n" + options), null)
                .getConfig("global-pack.actions.SUCCESSFUL");
    }

    @Test
    void limitsQueueCommandToEntryServer() {
        VelocityConfig success = action("execute-only-on-servers = [\"cola\"]");
        assertTrue(success.allowsCommandsOn("cola"));
        assertTrue(success.allowsCommandsOn("COLA"));
        assertFalse(success.allowsCommandsOn("shard-selector"));
        assertFalse(success.allowsCommandsOn("cola-2"));
        for (int i = 1; i <= 4; i++) {
            assertFalse(success.allowsCommandsOn("survival-" + i));
        }
    }

    @Test
    void unrestrictedOnlyWhenOptionIsAbsent() {
        assertTrue(action("").allowsCommandsOn("survival-1"));
        assertFalse(action("execute-only-on-servers = []").allowsCommandsOn("cola"));
        assertFalse(action("execute-only-on-servers = \"cola\"").allowsCommandsOn("cola"));
        assertTrue(action("execute-only-on-servers = [\"hub\", \"cola\"]").allowsCommandsOn("cola"));
    }
}
