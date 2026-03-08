package com.convallyria.forcepack.velocity.resourcepack;

import com.convallyria.forcepack.api.resourcepack.ResourcePack;
import com.convallyria.forcepack.api.resourcepack.ResourcePackVersion;
import com.convallyria.forcepack.velocity.ForcePackVelocity;
import com.convallyria.forcepack.velocity.config.VelocityConfig;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.player.ResourcePackInfo;
import net.kyori.adventure.text.Component;
import org.checkerframework.checker.nullness.qual.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class VelocityResourcePack extends ResourcePack {

    private final ForcePackVelocity velocityPlugin;
    private final String server;
    private final @Nullable String group;
    private final boolean fallback;
    private @Nullable VelocityResourcePack fallbackPack;

    public VelocityResourcePack(final ForcePackVelocity plugin, final String server, String url, String hash, int size, @Nullable String group, @Nullable ResourcePackVersion version) {
        this(plugin, server, url, hash, size, group, version, false);
    }

    public VelocityResourcePack(final ForcePackVelocity plugin, final String server, String url, String hash, int size, @Nullable String group, @Nullable ResourcePackVersion version, boolean fallback) {
        super(plugin, server, url, hash, size, version);
        this.velocityPlugin = plugin;
        this.server = server;
        this.group = group;
        this.fallback = fallback;
    }

    public @Nullable String getGroup() {
        return group;
    }

    public boolean isFallback() {
        return fallback;
    }

    public Optional<VelocityResourcePack> getFallbackPack() {
        return Optional.ofNullable(fallbackPack);
    }

    public void setFallbackPack(@Nullable VelocityResourcePack fallbackPack) {
        this.fallbackPack = fallbackPack;
    }

    @Override
    public void setResourcePack(UUID uuid) {
        final int delay = velocityPlugin.getConfig().getInt("delay-pack-sending-by");
        if (delay > 0) {
            velocityPlugin.getScheduler().executeDelayed(() -> runSetResourcePack(uuid), delay);
        } else {
            runSetResourcePack(uuid);
        }
    }

    private void runSetResourcePack(UUID uuid) {
        final Player player = velocityPlugin.getServer().getPlayer(uuid).orElse(null);
        if (player == null) return;

        final ResourcePackInfo.Builder infoBuilder = velocityPlugin.getServer()
                .createResourcePackBuilder(getURL())
                .setHash(getHashSum())
                .setId(this.uuid)
                .setShouldForce(velocityPlugin.getConfig().getBoolean("use-new-force-pack-screen", true));

        final VelocityConfig serverConfig;
        if (server.contains(ForcePackVelocity.GLOBAL_SERVER_NAME)) {
            serverConfig = velocityPlugin.getConfig().getConfig("global-pack");
            final List<String> excluded = serverConfig.getStringList("exclude");
            final Optional<ServerConnection> currentServer = player.getCurrentServer();
            if (currentServer.isPresent()) {
                if (excluded.contains(currentServer.get().getServerInfo().getName())) return;
            } else {
                velocityPlugin.log("Unable to check global resource pack exclusion list as player is not in a server!?");
            }
        } else {
            if (group != null) {
                VelocityConfig groupsRoot = velocityPlugin.getConfig().getConfig("groups");
                serverConfig = groupsRoot == null ? null : groupsRoot.getConfig(group);
            } else {
                VelocityConfig serversRoot = velocityPlugin.getConfig().getConfig("servers");
                serverConfig = serversRoot == null ? null : serversRoot.getConfig(server);
            }
        }

        if (serverConfig != null) {
            final VelocityConfig resourcePackConfig = serverConfig.getConfig("resourcepack");
            final String promptText = resourcePackConfig == null ? null : resourcePackConfig.getString("prompt");
            if (promptText != null) {
                final Component promptComponent = velocityPlugin.getMiniMessage().deserialize(promptText);
                infoBuilder.setPrompt(promptComponent);
            }
        }

        final ResourcePackInfo built = infoBuilder.build();
        player.sendResourcePackOffer(built);
        if (group != null) {
            velocityPlugin.log("Sending resource pack %s to %s", group, player.getUsername());
        } else {
            velocityPlugin.log("Sending resource pack to %s", player.getUsername());
        }
    }
}
