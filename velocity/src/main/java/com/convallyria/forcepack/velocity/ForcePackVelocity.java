package com.convallyria.forcepack.velocity;

import com.convallyria.forcepack.api.ForcePackPlatform;
import com.convallyria.forcepack.api.resourcepack.PackFormatResolver;
import com.convallyria.forcepack.api.resourcepack.ResourcePack;
import com.convallyria.forcepack.api.resourcepack.ResourcePackVersion;
import com.convallyria.forcepack.api.schedule.PlatformScheduler;
import com.convallyria.forcepack.api.utils.ClientVersion;
import com.convallyria.forcepack.api.utils.GeyserUtil;
import com.convallyria.forcepack.api.utils.HashingUtil;
import com.convallyria.forcepack.api.verification.ResourcePackURLData;
import com.convallyria.forcepack.velocity.command.Commands;
import com.convallyria.forcepack.velocity.config.VelocityConfig;
import com.convallyria.forcepack.velocity.handler.PackHandler;
import com.convallyria.forcepack.velocity.listener.ResourcePackListener;
import com.convallyria.forcepack.velocity.resourcepack.VelocityResourcePack;
import com.convallyria.forcepack.velocity.schedule.VelocityScheduler;
import com.convallyria.forcepack.webserver.ForcePackWebServer;
import com.convallyria.forcepack.webserver.downloader.WebServerDependencyDownloader;
import com.google.inject.Inject;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.event.EventManager;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.plugin.Dependency;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.PluginContainer;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ConsoleCommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import dev.vegui.SupabaseConnection;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bstats.velocity.Metrics;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.slf4j.Logger;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Collectors;

@Plugin(
        id = "forcepack",
        name = "ForcePack",
        version = "1.3.74",
        description = "Force players to use your server resource pack.",
        url = "https://www.convallyria.com",
        dependencies = {
            @Dependency(id = "viaversion", optional = true),
            @Dependency(id = "viabackwards", optional = true),
            @Dependency(id = "viarewind", optional = true)
        },
        authors = {"SamB440"}
)
public class ForcePackVelocity implements ForcePackPlatform {

    public static final String EMPTY_SERVER_NAME = "ForcePack-Empty-Server";
    public static final String GLOBAL_SERVER_NAME = "ForcePack-Global-Server";

    private final ProxyServer server;
    private final Logger logger;
    private final Commands commands;
    private final Path dataDirectory;
    private final Metrics.Factory metricsFactory;
    private final CommandManager commandManager;
    private final VelocityScheduler scheduler;

    private ForcePackWebServer webServer;
    private SupabaseConnection supabaseConnection;

    public Optional<ForcePackWebServer> getWebServer() {
        return Optional.ofNullable(webServer);
    }
    public final Set<UUID> temporaryExemptedPlayers = new HashSet<>();

    @Inject
    public ForcePackVelocity(PluginContainer container, ProxyServer server, Logger logger, @DataDirectory Path dataDirectory, Metrics.Factory metricsFactory, CommandManager commandManager) {
        this.server = server;
        this.logger = logger;
        this.commands = new Commands(this, container);
        this.dataDirectory = dataDirectory;
        this.metricsFactory = metricsFactory;
        this.commandManager = commandManager;
        this.scheduler = new VelocityScheduler(this);
    }

    private VelocityConfig config;
    private PackHandler packHandler;
    private final Set<ResourcePack> globalResourcePacks = new HashSet<>();
    private final Set<ResourcePack> resourcePacks = new HashSet<>();
    private final Map<UUID, VelocityResourcePack> resourcePackLookup = new HashMap<>();

    @Subscribe
    public void onProxyInitialization(ProxyInitializeEvent event) {
        getLogger().info("Enabling ForcePack (velocity)...");
        GeyserUtil.isGeyserInstalledHere = server.getPluginManager().getPlugin("geyser").isPresent();
        this.reloadConfig();

        final VelocityConfig webServerConfig = getConfig().getConfig("web-server");
        if (webServerConfig != null && webServerConfig.getBoolean("enabled")) {
            try {
                getLogger().info("Enabling web server...");
                getLogger().info("Downloading required dependencies, this might take a while! Subsequent startups will be faster.");
                WebServerDependencyDownloader.download(this, getDataDirectory(), this::log);
                getLogger().info("Finished downloading required dependencies.");
                final String configIp = webServerConfig.getString("server-ip", "localhost");
                final String serverIp = !configIp.equals("localhost") ? configIp : ForcePackWebServer.getIp();
                this.webServer = new ForcePackWebServer(dataDirectory, webServerConfig.getString("protocol", "http://"), serverIp, webServerConfig.getInt("port", 8080), webServerConfig.getBoolean("port-on-url", true));
                getLogger().info("Started web server.");
            } catch (IOException e) {
                getLogger().error("Error starting web server: {}", e.getMessage());
                getLogger().error("It is highly likely you need to open a port or change it in the config. Please see the config for further information.");
                return;
            }
        }

        this.packHandler = new PackHandler(this);
        this.supabaseConnection = new SupabaseConnection(this);
        this.supabaseConnection.initSync();

        this.loadResourcePacks(null);
        this.registerListeners();
        metricsFactory.make(this, 13678);
    }

    @Subscribe
    public void onShutdown(ProxyShutdownEvent event) {
        if (webServer != null) webServer.shutdown();
    }

    private void createConfig() {
        final Path dirPath = Path.of(dataDirectory + File.separator);
        final File dirFile = dirPath.toFile();
        if (!dirFile.exists()) {
            dirFile.mkdirs();
            try {
                final Path configPath = Path.of(dataDirectory + File.separator + "config.toml");
                Files.copy(this.getClass().getResourceAsStream("/config.toml"), configPath);
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
    }

    public void reloadConfig() {
        this.createConfig();
        this.config = new VelocityConfig(this);
    }

    public void reloadSupabase() {
        if (this.supabaseConnection == null) {
            this.supabaseConnection = new SupabaseConnection(this);
            this.supabaseConnection.initSync();
            return;
        }
        this.supabaseConnection.reloadSync();
    }

    private void registerListeners() {
        final EventManager eventManager = server.getEventManager();
        eventManager.register(this, new ResourcePackListener(this));

        if (!getConfig().getBoolean("disable-commands-until-loaded", false)) return;
        eventManager.register(this, CommandExecuteEvent.class, event -> {
            if (event.getCommandSource() instanceof Player) {
                Player player = (Player) event.getCommandSource();
                final String command = event.getCommand();
                if (getConfig().getStringList("exclude-commands").contains(command)) return;
                if (packHandler.isWaiting(player)) {
                    log("Stopping command '%s' because player has not loaded all their resource packs yet.", command);
                    event.setResult(CommandExecuteEvent.CommandResult.denied());
                }
            }
        });
    }

    public void loadResourcePacks(@Nullable Player player) {
        // Clear for reloads
        resourcePacks.clear();
        globalResourcePacks.clear();
        resourcePackLookup.clear();

        getWebServer().ifPresent(ForcePackWebServer::clearHostedPacks);

        this.checkUnload();
        this.checkGlobal();

        final boolean verifyPacks = getConfig().getBoolean("verify-resource-packs");
        final VelocityConfig groups = getConfig().getConfig("groups");
        if (groups != null) {
            addResourcePacks(player, "groups");
        }

        final VelocityConfig servers = getConfig().getConfig("servers");
        if (servers != null) {
            addResourcePacks(player, "servers");
        }

        if (!verifyPacks) {
            logger.info("Loaded {} resource packs without verification.", resourcePacks.size());
            return;
        }

        final ConsoleCommandSource consoleSender = this.getServer().getConsoleCommandSource();
        Component loadedMsg = Component.text("Loaded " + resourcePacks.size() + " verified resource packs.").color(NamedTextColor.GREEN);
        consoleSender.sendMessage(loadedMsg);
        if (player != null) player.sendMessage(loadedMsg);
    }

    private void addResourcePacks(@Nullable Player player, String rootName) {
        final boolean verifyPacks = getConfig().getBoolean("verify-resource-packs");
        final boolean groups = rootName.equals("groups");
        final String typeName = groups ? "group" : "server";
        VelocityConfig root = groups ? getConfig().getConfig("groups") : getConfig().getConfig("servers");
        if (root == null) return;
        for (String name : root.getKeys()) {
            log("Checking %s - %s", typeName, name);
            final VelocityConfig serverConfig = root.getConfig(name);
            final Map<String, VelocityConfig> configs = new HashMap<>();
            // Add the default fallback
            configs.put("default", serverConfig.getConfig("resourcepack"));
            final VelocityConfig versionConfig = serverConfig.getConfig("version");
            if (versionConfig != null) {
                log("Detected versioned resource packs for %s", name);
                for (String versionId : versionConfig.getKeys()) {
                    configs.put(versionId, versionConfig.getConfig(versionId).getConfig("resourcepack"));
                    log("Added version config %s for %s", versionId, name);
                }
            }

            configs.forEach((id, config) -> {
                if (config == null) {
                    log("Invalid resource pack config found for %s. You probably forgot to rename something!", id);
                    return;
                }

                this.registerResourcePack(serverConfig, config, id, name, typeName, groups, verifyPacks, player);
            });
        }
    }

    private void registerResourcePack(VelocityConfig rootServerConfig, VelocityConfig resourcePack, String id, String name, String typeName, boolean groups, boolean verifyPacks, @Nullable Player player) {
        final List<String> fallbackUrls = getFallbackUrls(resourcePack);
        final List<String> fallbackHashes = getFallbackHashes(resourcePack);
        final String fallbackHost = getFallbackHost();
        final List<String> rpids = getResourcePackSlugs(resourcePack);

        if (!rpids.isEmpty()) {
            for (int i = 0; i < rpids.size(); i++) {
                final SlugBranch slugBranch = parseSlugAndBranch(rpids.get(i));
                if (slugBranch.slug.isEmpty()) {
                    failOrLogStrict("Found empty resource pack slug in " + typeName + " '" + name + "'.");
                    continue;
                }
                final dev.vegui.ResolvedResourcePack resolved = supabaseConnection.getResourcePacksManager().getResourcePackBySlug(slugBranch.slug, slugBranch.branch);
                if (resolved == null) {
                    final String branchName = slugBranch.branch == null ? supabaseConnection.getResourcePacksManager().getDefaultBranch() : slugBranch.branch;
                    if (supabaseConnection.getResourcePacksManager().hasPackSlug(slugBranch.slug)) {
                        getLogger().warn("Resource pack slug '{}@{}' exists but has no source deployment yet. Skipping for {} '{}'.", slugBranch.slug, branchName, typeName, name);
                    } else {
                        failOrLogStrict("Unable to find resource pack slug '" + slugBranch.slug + "@" + branchName + "' in Supabase for " + typeName + " '" + name + "'.");
                    }
                    continue;
                }

                final String branchName = slugBranch.branch == null ? resolved.getDeployment().getBranch() : slugBranch.branch;
                getLogger().info(
                        "Applying Supabase resource pack {}@{} to {} '{}': deploymentId={} createdAt={} url={}",
                        slugBranch.slug,
                        branchName,
                        typeName,
                        name,
                        resolved.getDeployment().getId(),
                        resolved.getDeployment().getCreated_at(),
                        resolved.getDeployment().getFile_url()
                );

                String fallbackUrl = getIndexedValue(fallbackUrls, i);
                if (fallbackUrl == null || fallbackUrl.isEmpty()) {
                    fallbackUrl = buildFallbackUrlFromHost(resolved.getDeployment().getFile_url(), fallbackHost);
                }
                final String fallbackHash = getIndexedValue(fallbackHashes, i);
                this.handleRegister(
                        rootServerConfig,
                        resourcePack,
                        name + "#" + slugBranch.slug,
                        id,
                        typeName,
                        resolved.getDeployment().getFile_url(),
                        resolved.getDeployment().getFile_hash(),
                        fallbackUrl,
                        fallbackHash,
                        groups,
                        verifyPacks,
                        player
                );
            }
            return;
        }

        List<String> urls = resourcePack.getStringList("urls");
        if (urls.isEmpty()) {
            urls = List.of(resourcePack.getString("url", ""));
        }

        List<String> hashes = resourcePack.getStringList("hashes");
        if (hashes.isEmpty()) {
            hashes = List.of(resourcePack.getString("hash", ""));
        }

        final boolean generateHash = resourcePack.getBoolean("generate-hash", false);
        if (!generateHash && urls.size() != hashes.size()) {
            getLogger().error("There are not the same amount of URLs and hashes! Please provide a hash for every resource pack URL! ({}, {})", id, name);
            getLogger().error("Hint: Enabling generate-hash will auto-generate missing hashes");
        }

        for (int i = 0; i < urls.size(); i++) {
            final String url = urls.get(i);
            final String hash = i >= hashes.size() ? null : hashes.get(i);
            String fallbackUrl = getIndexedValue(fallbackUrls, i);
            if (fallbackUrl == null || fallbackUrl.isEmpty()) {
                fallbackUrl = buildFallbackUrlFromHost(url, fallbackHost);
            }
            final String fallbackHash = getIndexedValue(fallbackHashes, i);
            this.handleRegister(rootServerConfig, resourcePack, name, id, typeName, url, hash, fallbackUrl, fallbackHash, groups, verifyPacks, player);
        }
    }

    private void handleRegister(VelocityConfig rootServerConfig, VelocityConfig resourcePack, String name, String id, String typeName, String url, @Nullable String hash, @Nullable String fallbackUrl, @Nullable String fallbackHash, boolean groups, boolean verifyPacks, @Nullable Player player) {
        final PackData packData = createPackData(resourcePack, url, hash, name, typeName, name, id, verifyPacks, player, true);
        if (packData == null) return;

        ResourcePackVersion version = null;
        try {
            version = getVersionFromId(id);
        } catch (IllegalArgumentException ignored) {}

        if (groups) {
            final boolean exact = rootServerConfig.getBoolean("exact-match");
            for (String serverName : rootServerConfig.getStringList("servers")) {
                for (RegisteredServer registeredServer : server.getAllServers()) {
                    final String serverInfoName = registeredServer.getServerInfo().getName();
                    final boolean matches = exact ?
                            serverInfoName.equals(serverName) :
                            serverInfoName.contains(serverName);
                    if (!matches) continue;
                    final VelocityResourcePack pack = new VelocityResourcePack(this, serverInfoName, packData.url, packData.hash, packData.size, name, version);
                    final VelocityResourcePack fallbackPack = buildFallbackPack(resourcePack, name + "-fallback", typeName, name, id, fallbackUrl, fallbackHash, verifyPacks, player, serverInfoName, name, version, packData.hash);
                    if (fallbackPack != null) {
                        pack.setFallbackPack(fallbackPack);
                        trackPack(fallbackPack, false, false);
                    }
                    trackPack(pack, true, false);
                    log("Added resource pack for server %s (%s)", serverInfoName, pack.getUUID().toString());
                }
            }
        } else {
            final VelocityResourcePack pack = new VelocityResourcePack(this, name, packData.url, packData.hash, packData.size, null, version);
            final VelocityResourcePack fallbackPack = buildFallbackPack(resourcePack, name + "-fallback", typeName, name, id, fallbackUrl, fallbackHash, verifyPacks, player, name, null, version, packData.hash);
            if (fallbackPack != null) {
                pack.setFallbackPack(fallbackPack);
                trackPack(fallbackPack, false, false);
            }
            trackPack(pack, true, false);
        }
    }

    private void checkUnload() {
        final VelocityConfig unloadPack = getConfig().getConfig("unload-pack");
        final boolean enableUnload = unloadPack.getBoolean("enable");
        if (enableUnload) {
            String url = unloadPack.getString("url", "");

            url = this.checkLocalHostUrl(url);
            this.checkValidEnding(url);
            this.checkForRehost(url, "unload-pack");

            String hash = unloadPack.getString("hash");

            ResourcePackURLData data = this.tryGenerateHash(unloadPack, url, hash, new AtomicInteger(0));
            if (data != null) hash = data.getUrlHash();

            final VelocityResourcePack resourcePack = new VelocityResourcePack(this, EMPTY_SERVER_NAME, url, hash, 0, null, null);
            trackPack(resourcePack, true, false);
        }
    }

    private void checkGlobal() {
        final VelocityConfig globalPack = getConfig().getConfig("global-pack");
        if (globalPack == null) return;

        final boolean enableGlobal = globalPack.getBoolean("enable");
        if (!enableGlobal) return;

        final boolean verifyPacks = getConfig().getBoolean("verify-resource-packs");
        final Map<ResourcePackVersion, VelocityConfig> configs = new HashMap<>();

        final VelocityConfig versionConfig = globalPack.getConfig("version");
        if (versionConfig != null) {
            log("Detected versioned resource packs for global pack");
            for (String versionId : versionConfig.getKeys()) {
                try {
                    configs.put(getVersionFromId(versionId), versionConfig.getConfig(versionId));
                    log("Added version config %s for global pack", versionId);
                } catch (IllegalArgumentException e) {
                    logger.error(e.getMessage());
                }
            }
        }

        // Register the default only if it has data associated with it
        if (globalPack.getString("url") != null || !globalPack.getStringList("urls").isEmpty() || !getResourcePackSlugs(globalPack).isEmpty()) {
            // Add the default fallback
            configs.put(null, globalPack);
            log("Registered default global pack");
        }

        configs.forEach((id, config) -> {
            final List<String> rpids = getResourcePackSlugs(config);
            if (!rpids.isEmpty()) {
                for (String rawSlug : rpids) {
                    final SlugBranch slugBranch = parseSlugAndBranch(rawSlug);
                    if (slugBranch.slug.isEmpty()) {
                        failOrLogStrict("Found empty resource pack slug in global-pack.");
                        continue;
                    }

                    final dev.vegui.ResolvedResourcePack resolved = supabaseConnection.getResourcePacksManager().getResourcePackBySlug(slugBranch.slug, slugBranch.branch);
                    if (resolved == null) {
                        final String branchName = slugBranch.branch == null ? supabaseConnection.getResourcePacksManager().getDefaultBranch() : slugBranch.branch;
                        if (supabaseConnection.getResourcePacksManager().hasPackSlug(slugBranch.slug)) {
                            getLogger().warn("Global resource pack slug '{}@{}' exists but has no source deployment yet. Skipping.", slugBranch.slug, branchName);
                        } else {
                            failOrLogStrict("Unable to find global resource pack slug '" + slugBranch.slug + "@" + branchName + "' in Supabase.");
                        }
                        continue;
                    }

                    final String branchName = slugBranch.branch == null ? resolved.getDeployment().getBranch() : slugBranch.branch;
                    getLogger().info(
                            "Applying Supabase global resource pack {}@{}: deploymentId={} createdAt={} url={}",
                            slugBranch.slug,
                            branchName,
                            resolved.getDeployment().getId(),
                            resolved.getDeployment().getCreated_at(),
                            resolved.getDeployment().getFile_url()
                    );

                    this.registerGlobalResourcePack(config, id, resolved.getDeployment().getFile_url(), resolved.getDeployment().getFile_hash(), null, null, verifyPacks);
                }
                return;
            }

            List<String> urls = config.getStringList("urls");
            if (urls.isEmpty()) {
                urls = List.of(config.getString("url", ""));
            }

            List<String> hashes = config.getStringList("hashes");
            if (hashes.isEmpty()) {
                hashes = List.of(config.getString("hash", ""));
            }

            final List<String> fallbackUrls = getFallbackUrls(config);
            final List<String> fallbackHashes = getFallbackHashes(config);
            final String fallbackHost = getFallbackHost();
            final boolean generateHash = config.getBoolean("generate-hash", false);
            if (!generateHash && urls.size() != hashes.size()) {
                getLogger().error("[global-pack] There are not the same amount of URLs and hashes! Please provide a hash for every resource pack URL! ({})", id);
                getLogger().error("Hint: Enabling generate-hash will auto-generate missing hashes");
            }

            for (int i = 0; i < urls.size(); i++) {
                final String url = urls.get(i);
                final String hash = i >= hashes.size() ? null : hashes.get(i);
                String fallbackUrl = getIndexedValue(fallbackUrls, i);
                if (fallbackUrl == null || fallbackUrl.isEmpty()) {
                    fallbackUrl = buildFallbackUrlFromHost(url, fallbackHost);
                }
                final String fallbackHash = getIndexedValue(fallbackHashes, i);
                this.registerGlobalResourcePack(config, id, url, hash, fallbackUrl, fallbackHash, verifyPacks);
            }
        });
    }

    private void registerGlobalResourcePack(VelocityConfig globalPack, @Nullable ResourcePackVersion version, String url, String hash, @Nullable String fallbackUrl, @Nullable String fallbackHash, boolean verifyPacks) {
        final String versionId = version == null ? "default" : (version.min() + "-" + version.max());
        final PackData packData = createPackData(globalPack, url, hash, "global-pack", "global-pack", GLOBAL_SERVER_NAME, versionId, verifyPacks, null, true);
        if (packData == null) return;

        final String serverName = GLOBAL_SERVER_NAME + "-" + packData.url;
        final VelocityResourcePack resourcePack = new VelocityResourcePack(this, serverName, packData.url, packData.hash, packData.size, null, version);
        final VelocityResourcePack fallbackPack = buildFallbackPack(globalPack, "global-pack-fallback", "global-pack", GLOBAL_SERVER_NAME, versionId, fallbackUrl, fallbackHash, verifyPacks, null, serverName, null, version, packData.hash);
        if (fallbackPack != null) {
            resourcePack.setFallbackPack(fallbackPack);
            trackPack(fallbackPack, false, false);
        }
        trackPack(resourcePack, true, true);
    }

    private String checkLocalHostUrl(String url) {
        if (url.startsWith("forcepack://")) { // Localhost
            final File generatedFilePath = new File(getDataDirectory() + File.separator + url.replace("forcepack://", ""));
            log("Using local resource pack host for " + url + " (" + generatedFilePath + ")");
            if (getWebServer().isEmpty()) {
                getLogger().error("Unable to locally host resource pack '{}' because the web server is not active!", url);
                return url;
            }
            webServer.addHostedPack(generatedFilePath);
            url = webServer.getHostedEndpoint(url);
        }
        return url;
    }

    private void checkValidEnding(String url) {
        if (!isValidEnding(url)) {
            getLogger().error("Your URL has an invalid or unknown format. " +
                    "URLs must have no redirects and use the .zip extension. If you are using Dropbox, change dl=0 to dl=1.");
            getLogger().error("ForcePack will still load in the event this check is incorrect. Please make an issue or pull request if this is so.");
        }
    }

    private void checkForRehost(String url, String section) {
        if (isDefaultHost(url)) {
            getLogger().warn("[{}] You are using a default resource pack provided by the plugin. " +
                    " It's highly recommended you re-host this pack using the webserver or on a CDN such as https://mc-packs.net for faster load times. " +
                    "Leaving this as default potentially sends a lot of requests to my personal web server, which isn't ideal!", section);
            getLogger().warn("ForcePack will still load and function like normally.");
        }

        getBlacklistedSite(url).ifPresent(blacklistedSite -> {
            getLogger().error("Invalid resource pack site used! '{}' cannot be used for hosting resource packs!", blacklistedSite);
        });
    }

    @Nullable
    private ResourcePackURLData tryGenerateHash(VelocityConfig resourcePack, String url, String hash, AtomicInteger sizeInMB) {
        if (resourcePack.getBoolean("generate-hash", false)) {
            getLogger().info("Auto-generating resource pack hash.");
            getLogger().info("Downloading resource pack for hash generation...");
            try {
                ResourcePackURLData data = HashingUtil.performPackCheck(url, hash);
                getLogger().info("Size of resource pack: {} MB", data.getSize());
                sizeInMB.set(data.getSize());
                getLogger().info("Auto-generated resource pack hash: {}", data.getUrlHash());
                return data;
            } catch (Exception e) {
                getLogger().error("Unable to auto-generate resource pack hash, reverting to config setting", e);
            }
        }
        return null;
    }

    private List<String> getFallbackUrls(VelocityConfig config) {
        List<String> urls = config.getStringList("fallback_urls");
        if (urls.isEmpty()) {
            final String fallbackUrl = config.getString("fallback_url");
            if (fallbackUrl != null && !fallbackUrl.isEmpty()) {
                urls = List.of(fallbackUrl);
            }
        }
        return urls;
    }

    private List<String> getFallbackHashes(VelocityConfig config) {
        List<String> hashes = config.getStringList("fallback_hashes");
        if (hashes.isEmpty()) {
            final String fallbackHash = config.getString("fallback_hash");
            if (fallbackHash != null && !fallbackHash.isEmpty()) {
                hashes = List.of(fallbackHash);
            }
        }
        return hashes;
    }

    private @Nullable String getFallbackHost() {
        final String global = getConfig().getString("supabase.fallback-host");
        if (global != null && !global.isEmpty()) {
            return global;
        }

        return null;
    }

    private @Nullable String buildFallbackUrlFromHost(String originalUrl, @Nullable String fallbackHost) {
        if (fallbackHost == null || fallbackHost.isEmpty()) return null;

        try {
            final URI original = new URI(originalUrl);
            final URI hostUri = new URI(fallbackHost);
            final String scheme = hostUri.getScheme();
            final String host = hostUri.getHost();
            final int port = hostUri.getPort();
            if (scheme == null || host == null) {
                getLogger().error("Invalid fallback host '{}'. Expected format like https://cdn.example.com", fallbackHost);
                return null;
            }

            return new URI(
                    scheme,
                    hostUri.getUserInfo(),
                    host,
                    port,
                    original.getPath(),
                    original.getQuery(),
                    original.getFragment()
            ).toString();
        } catch (URISyntaxException e) {
            getLogger().error("Failed to build fallback URL from host '{}': {}", fallbackHost, e.getMessage());
            return null;
        }
    }

    private List<String> getResourcePackSlugs(VelocityConfig config) {
        List<String> rpids = config.getStringList("rpids");
        if (!rpids.isEmpty()) return rpids;

        rpids = config.getStringList("slugs");
        if (!rpids.isEmpty()) return rpids;

        final String rpid = config.getString("rpid");
        if (rpid != null && !rpid.isEmpty()) {
            return List.of(rpid);
        }

        final String slug = config.getString("slug");
        if (slug != null && !slug.isEmpty()) {
            return List.of(slug);
        }

        return List.of();
    }

    private boolean isStrictSupabaseValidationEnabled() {
        return getConfig().getBoolean("supabase.strict-rpids", false);
    }

    private void failOrLogStrict(String message) {
        if (isStrictSupabaseValidationEnabled()) {
            throw new IllegalStateException(message);
        }
        getLogger().error(message);
    }

    private SlugBranch parseSlugAndBranch(String value) {
        final String trimmed = value == null ? "" : value.trim();
        final int delimiter = trimmed.lastIndexOf('@');
        if (delimiter <= 0 || delimiter >= trimmed.length() - 1) {
            return new SlugBranch(trimmed, null);
        }

        final String slug = trimmed.substring(0, delimiter).trim();
        final String branch = trimmed.substring(delimiter + 1).trim();
        return new SlugBranch(slug, branch.isEmpty() ? null : branch);
    }

    @Nullable
    private String getIndexedValue(List<String> values, int index) {
        if (values.isEmpty()) return null;
        if (index < values.size()) return values.get(index);
        if (values.size() == 1) return values.get(0);
        return null;
    }

    private void trackPack(VelocityResourcePack pack, boolean includeInSearch, boolean global) {
        if (includeInSearch) {
            resourcePacks.add(pack);
        }
        if (global) {
            globalResourcePacks.add(pack);
        }
        resourcePackLookup.put(pack.getUUID(), pack);
    }

    private static class PackData {
        private final String url;
        private final String hash;
        private final int size;

        private PackData(String url, String hash, int size) {
            this.url = url;
            this.hash = hash;
            this.size = size;
        }
    }

    private static class SlugBranch {
        private final String slug;
        private final @Nullable String branch;

        private SlugBranch(String slug, @Nullable String branch) {
            this.slug = slug;
            this.branch = branch;
        }
    }

    private @Nullable PackData createPackData(VelocityConfig resourcePack, String url, @Nullable String hash, String sectionName, String typeName, String name, String id, boolean verifyPacks, @Nullable Player player, boolean notifyOnSuccess) {
        final ConsoleCommandSource consoleSender = this.getServer().getConsoleCommandSource();
        if (url.isEmpty()) {
            logger.error("No URL found for {}. Did you set up the config correctly?", name);
        }

        AtomicInteger sizeInMB = new AtomicInteger();

        url = this.checkLocalHostUrl(url);
        this.checkValidEnding(url);
        this.checkForRehost(url, sectionName);

        ResourcePackURLData data = this.tryGenerateHash(resourcePack, url, hash, sizeInMB);
        if (data != null) hash = data.getUrlHash();

        if (getConfig().getBoolean("enable-mc-164316-fix", false)) {
            url = url + "#" + hash;
        }

        if (verifyPacks) {
            try {
                Consumer<Integer> consumer = (size) -> {
                    getLogger().info("Performing version size check for {} ({})...", name, id);
                    for (ClientVersion clientVersion : ClientVersion.values()) {
                        String sizeStr = clientVersion.getDisplay() + " (" + clientVersion.getMaxSizeMB() + " MB): ";
                        if (clientVersion.getMaxSizeMB() < size) {
                            logger.info("{}Unsupported.", sizeStr);
                        } else {
                            logger.info("{}Supported.", sizeStr);
                        }
                    }

                    sizeInMB.set(size);
                };

                if (data == null) {
                    data = HashingUtil.performPackCheck(url, hash);
                }

                consumer.accept(data.getSize());

                if (hash == null || !hash.equalsIgnoreCase(data.getUrlHash())) {
                    this.getLogger().error("-----------------------------------------------");
                    this.getLogger().error("Your hash does not match the URL file provided!");
                    this.getLogger().error("Target {}: {} ({})", typeName, name, id);
                    this.getLogger().error("The URL hash returned: {}", data.getUrlHash());
                    this.getLogger().error("Your config hash returned: {}", data.getConfigHash());
                    this.getLogger().error("Please provide a correct SHA-1 hash!");
                    this.getLogger().error("-----------------------------------------------");
                    return null;
                } else if (notifyOnSuccess) {
                    Component hashMsg = Component.text("Hash verification complete for " + typeName + " " + name + " (" + id + ").").color(NamedTextColor.GREEN);
                    consoleSender.sendMessage(hashMsg);
                    if (player != null) player.sendMessage(hashMsg);
                }
            } catch (Exception e) {
                this.getLogger().error("Please provide a correct SHA-1 hash/url!", e);
            }
        }

        return new PackData(url, hash, sizeInMB.get());
    }

    private @Nullable VelocityResourcePack buildFallbackPack(VelocityConfig resourcePackConfig, String sectionName, String typeName, String name, String id, @Nullable String fallbackUrl, @Nullable String fallbackHash, boolean verifyPacks, @Nullable Player player, String serverName, @Nullable String group, @Nullable ResourcePackVersion version, @Nullable String mainHash) {
        if (fallbackUrl == null || fallbackUrl.isEmpty()) return null;

        String hashToUse = fallbackHash;
        if (hashToUse != null && hashToUse.isEmpty()) {
            hashToUse = null;
        }
        if (hashToUse == null) {
            hashToUse = mainHash;
        }
        if (hashToUse == null) {
            getLogger().warn("Fallback resource pack for {} has no hash configured; skipping fallback registration.", name);
            return null;
        }

        final PackData fallbackData = createPackData(resourcePackConfig, fallbackUrl, hashToUse, sectionName, typeName, name, id, verifyPacks, player, false);
        if (fallbackData == null) return null;

        final VelocityResourcePack fallbackPack = new VelocityResourcePack(this, serverName, fallbackData.url, fallbackData.hash, fallbackData.size, group, version, true);
        log("Registered fallback resource pack for %s (%s)", serverName, fallbackPack.getUUID());
        return fallbackPack;
    }

    public ProxyServer getServer() {
        return server;
    }

    public Logger getLogger() {
        return logger;
    }

    public Path getDataDirectory() {
        return dataDirectory;
    }

    public VelocityConfig getConfig() {
        return config;
    }

    @Override
    public Set<ResourcePack> getResourcePacks() {
        return Collections.unmodifiableSet(resourcePacks);
    }

    public Optional<VelocityResourcePack> getResourcePackById(UUID uuid) {
        return Optional.ofNullable(resourcePackLookup.get(uuid));
    }

    @Override
    public PlatformScheduler<?> getScheduler() {
        return scheduler;
    }

    @Override
    public boolean exemptNextResourcePackSend(UUID uuid) {
        return temporaryExemptedPlayers.add(uuid);
    }

    @Override
    public Set<ResourcePack> getPacksForVersion(int protocolVersion) {
        throw new IllegalStateException("Use getPacksByServerAndVersion for Velocity");
    }

    public Optional<Set<ResourcePack>> getPacksByServerAndVersion(final String server, final ProtocolVersion version) {
        final int protocolVersion = version.getProtocol();
        final double packFormat = PackFormatResolver.getPackFormat(protocolVersion);
        return searchForValidPacks(resourcePacks, server, version, packFormat).or(() -> searchForValidPacks(globalResourcePacks, GLOBAL_SERVER_NAME, version, packFormat));
    }

    private Optional<Set<ResourcePack>> searchForValidPacks(Set<ResourcePack> packs, String serverName, final ProtocolVersion protocolVersion, double packVersion) {
        log("Searching for a resource pack with pack version %f", packVersion);

        Set<ResourcePack> validPacks = new HashSet<>(packs.size());
        boolean hasVersionOverride = false;
        for (ResourcePack resourcePack : packs.stream().filter(pack -> {
            boolean matches = pack.getServer().equals(serverName) || (serverName.equals(GLOBAL_SERVER_NAME) && pack.getServer().contains(GLOBAL_SERVER_NAME));
            if (!matches) log("Filtering out %s: %s != %s", pack.getUUID().toString(), pack.getServer(), serverName);
            return matches;
        }).collect(Collectors.toList())) {
            final Optional<ResourcePackVersion> version = resourcePack.getVersion();
            log("Trying resource pack %s (%s)", resourcePack.getURL(), version.map(resourcePackVersion -> resourcePackVersion.min() + "-" + resourcePackVersion.max()).orElse("none"));

            final boolean inVersion = version.isEmpty() || version.get().inVersion(packVersion);
            if (!inVersion) continue;

            if (version.isPresent()) {
                hasVersionOverride = true;
            }

            validPacks.add(resourcePack);
            log("Added resource pack %s", resourcePack.getURL());
            if (protocolVersion.getProtocol() < 765) { // If < 1.20.3, only one pack can be applied.
                break;
            }
        }

        if (!validPacks.isEmpty()) {
            log("Found valid resource packs (%d)", validPacks.size());
            // If we found version-specific resource packs, use those instead of the fallback
            if (hasVersionOverride) {
                validPacks = validPacks.stream().filter(pack -> pack.getVersion().isPresent()).collect(Collectors.toSet());
            }

            log("Found valid resource packs (filtered to: %d)", validPacks.size());

            for (ResourcePack validPack : validPacks) {
                log("Chosen resource pack %s", validPack.getURL());
            }
            return Optional.of(validPacks);
        }

        log("No valid resource packs found");
        return Optional.empty();
    }

    public PackHandler getPackHandler() {
        return packHandler;
    }

    private MiniMessage miniMessage;

    public MiniMessage getMiniMessage() {
        if (miniMessage != null) return this.miniMessage;
        return this.miniMessage = MiniMessage.miniMessage();
    }

    @Override
    public void log(String info, Object... format) {
        if (this.getConfig().getBoolean("debug")) this.getLogger().info(String.format(info, format));
    }
}
