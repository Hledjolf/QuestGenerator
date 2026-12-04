package questgenerator.hytale;

import com.hypixel.hytale.server.core.event.events.BootEvent;
import com.hypixel.hytale.server.core.event.events.player.AddPlayerToWorldEvent;
import com.hypixel.hytale.server.core.event.events.player.PlayerChatEvent;
import com.hypixel.hytale.server.core.event.events.player.PlayerDisconnectEvent;
import com.hypixel.hytale.server.core.event.events.player.PlayerReadyEvent;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import questgenerator.api.QuestGeneratorApi;
import questgenerator.json.Json;
import questgenerator.load.ModContent;
import questgenerator.load.PackCommands;
import questgenerator.model.Problem;
import questgenerator.model.Quest;
import questgenerator.run.Engine;
import questgenerator.run.Instance;
import questgenerator.hytale.window.QuestLogWindow;
import questgenerator.run.Event;
import questgenerator.run.QuestLog;

/**
 * QuestGenerator for Hytale. At boot it reads every mod's quest sidecars, restores the saved instances and starts
 * ticking once a second on the default world's thread, where every quest call runs. Game events reach the core
 * through {@link Signals}; {@code /quest} is {@link QuestCommand}. Instances are saved to {@code instances.json}
 * every minute, on {@code /quest save} and at shutdown; {@code quests.log} records what happened.
 */
public final class QuestGeneratorPlugin extends JavaPlugin {
    private static final long SAVE_EVERY = 60;

    private volatile Engine engine;
    private volatile HytaleHost host;
    private final Conversations conversations = new Conversations(this);
    private final Guide guide = new Guide();
    private final Constructors constructors = new Constructors(this);
    /** Which quests each player tracks on screen, and the mirror into Hytale's tracker. */
    private final questgenerator.run.Tracker tracker = new questgenerator.run.Tracker();
    private final TrackerMirror mirror = new TrackerMirror(this::warn);
    private final List<String> questIds = new ArrayList<>();
    private int refused;
    private final ConcurrentLinkedQueue<Runnable> later = new ConcurrentLinkedQueue<>();
    private ScheduledExecutorService ticker;
    private long ticks;

    public QuestGeneratorPlugin(JavaPluginInit init) {
        super(init);
        instance = this;
    }

    private static volatile QuestGeneratorPlugin instance;

    /** The running plugin (the constructor's shared catalog asks it for BuffEffects' boons), or null. */
    static QuestGeneratorPlugin instance() {
        return instance;
    }

    /** How long after a player is ready their quests start and talk (a new world's client shows chat late). */
    static final long JOIN_DELAY_SECONDS = 5;

    @Override
    protected void setup() {
        QuestLogWindow.names = HytaleHost::name;
        Signals.register(this);
        // Generous Operator's quest-item slot: it has set up before us, since we require it.
        if (QuestItemSlot.register()) info("registered as Generous Operator's quest-item source");
        else getLogger().atWarning().log("[QuestGenerator] Generous Operator refused the quest-item source (not set up, or older than 1.1)");
        // The API is published now, so mods that set up after us (a calendar's occasion source) can register before
        // the quests have booted; calls wait for the engine (an empty answer before it), registrations are kept.
        QuestGeneratorApi.publish(() -> engine, new QuestGeneratorApi.Runner() {
            @Override
            public <T> T call(Supplier<T> work) {
                return engine == null ? work.get() : onWorldAndWait(work);
            }
        });
        questCommand = new QuestCommand(this);
        getCommandRegistry().registerCommand(questCommand);
        getEventRegistry().registerGlobal(PlayerReadyEvent.class, (PlayerReadyEvent e) -> {
            PlayerRef p = e.getPlayerRef() == null || !e.getPlayerRef().isValid() ? null
                    : e.getPlayerRef().getStore().getComponent(e.getPlayerRef(), PlayerRef.getComponentType());
            if (p != null) {
                String id = p.getUuid().toString();
                // A few seconds' wait: what a quest says as it starts on joining was sent before the client showed
                // chat, and lost (playtest 2026-11-12, First Steps s1.1).
                com.hypixel.hytale.server.core.HytaleServer.SCHEDULED_EXECUTOR.schedule(() -> onWorld(() -> {
                    mirror.forget(id);
                    if (engine != null && HytaleHost.player(id) != null) {
                        host.tellMissed(id);
                        engine.playerJoined(id);
                    }
                }), JOIN_DELAY_SECONDS, TimeUnit.SECONDS);
            }
        });
        // Entering another world: a dungeon instance, or through a portal (enter). Joining the default world isn't.
        getEventRegistry().registerGlobal(AddPlayerToWorldEvent.class, (AddPlayerToWorldEvent e) -> {
            World to = e.getWorld();
            World home = HytaleHost.world();
            PlayerRef p = e.getHolder() == null ? null : e.getHolder().getComponent(PlayerRef.getComponentType());
            if (to == null || p == null || to == home) return;
            String id = p.getUuid().toString();
            String name = to.getName();
            signal(Event.of("enter", id).named(name, worldKind(name)));
        });
        getEventRegistry().registerGlobal(PlayerDisconnectEvent.class, (PlayerDisconnectEvent e) -> {
            String id = e.getPlayerRef().getUuid().toString();
            onWorld(() -> {
                constructors.left(id);
                mirror.forget(id);
                if (engine != null) engine.playerLeft(id);
            });
        });
        // Chat is async: read it here, count it on the world thread (hytale.md, "said").
        getEventRegistry().<String, PlayerChatEvent>registerAsyncGlobal(PlayerChatEvent.class, f -> f.thenApply(e -> {
            if (!e.isCancelled() && e.getSender() != null) {
                String id = e.getSender().getUuid().toString();
                String text = e.getContent();
                // An answer's number goes to the conversation, not to everyone's chat.
                boolean pick = conversations.isNumberPick(id, text);
                if (pick) e.setCancelled(true);
                onWorld(() -> {
                    if (engine == null) return;
                    if (!pick) {
                        HytaleHost.Pos p = HytaleHost.entityPos(id);
                        Event ev = Event.of("speak", id).saying(text);
                        signalNow(p == null ? ev : ev.at(p.x(), p.y(), p.z()));
                    }
                    conversations.chat(engine, id, text);
                });
            }
            return e;
        }));
        getEventRegistry().register(BootEvent.class, e -> {
            Thread t = new Thread(this::boot, "questgenerator-boot");
            t.setDaemon(true);
            t.start();
        });
    }

    @Override
    protected void shutdown() {
        QuestGeneratorApi.withdraw();
        QuestItemSlot.unregister();
        if (ticker != null) ticker.shutdownNow();
        for (String p : mirror.players()) mirror.clear(p);
        if (engine != null) getLogger().atInfo().log("[QuestGenerator] %s", save());
    }

    // ---- boot ---------------------------------------------------------------------------------------------

    private void boot() {
        try {
            World w = null;
            for (int k = 0; k < 600 && (w = HytaleHost.world()) == null; k++) Thread.sleep(200);
            if (w == null) {
                warn("No default world after two minutes: quests are off.");
                return;
            }
            HytaleHost.readWorldSpawn(this::info);
            settings.read(getDataDirectory(), this::warn);
            Rewards rewards = Rewards.find(this::info);
            info(rewards == null ? "Generous Operator isn't installed (or is older than 1.1): quest rewards are skipped."
                    : "Rewards through Generous Operator (API " + rewards.version() + ").");
            // Our zone treasure kits, as Generous Operator rates and trusts them: for the server's quests
            // (the constructor's) and for ours (Sample: Treasure). A little later: at boot its catalogs may not be read.
            if (rewards != null) com.hypixel.hytale.server.core.HytaleServer.SCHEDULED_EXECUTOR.schedule(() -> {
                for (String kit : Constructors.ownKits()) {
                    if (!kit.contains("/treasure-z")) continue;
                    String forDefault = rewards.check(kit, null, questgenerator.construct.Compiler.MOD);
                    String forUs = rewards.check(kit, null, "Hledjolf:QuestGenerator");
                    info("kit " + kit + ": zone " + rewards.zone(kit, questgenerator.construct.Compiler.MOD) + "; for default "
                            + (forDefault == null ? "ok" : forDefault) + "; for QuestGenerator " + (forUs == null ? "ok" : forUs));
                }
                // Every kit the constructor's Reward list can't offer, and why (Generous Operator's refusal), with
                // each kit's zone: so a kit missing from the list can be told from the log (2026-11-18 playtest).
                StringBuilder zones = new StringBuilder();
                for (Rewards.Kit k : rewards.kits()) {
                    String why = rewards.check(k.id(), null, questgenerator.construct.Compiler.MOD);
                    if (why != null) info("kit " + k.id() + " is refused for the server's quests: " + why);
                    zones.append(zones.length() == 0 ? "" : ", ").append(k.id().substring(k.id().indexOf('/') + 1)).append(' ')
                            .append(rewards.zone(k.id(), questgenerator.construct.Compiler.MOD));
                }
                info("kit zones (Generous Operator's power verdict): " + zones);
            }, 20, TimeUnit.SECONDS);
            List<ModContent> contents = read();
            Map<String, Object> saved = readSave();
            host = new HytaleHost(this, rewards);
            onWorld(() -> {
                Engine e = new Engine(host, "hytale", System.nanoTime());
                for (ModContent c : contents) e.add(c);
                for (String n : constructors.addTests(e)) questLog("restore: " + n);
                if (saved != null) {
                    for (String n : e.restore(saved)) questLog("restore: " + n);
                    restorePending(saved);
                    guide.restore(saved);
                    tracker.restore(saved.get("tracking"));
                    host.restoreLater(saved.get("missedBanners"));
                }
                constructors.tidyTests(e);
                engine = e;
                for (String placed : guide.ensure(e.talks().givers(), host.pendingRemoval::add)) {
                    info(placed);
                    questLog(placed);
                }
                guide.nameplates(e.talks().givers());
                knowGivers(e);
                // The Quest Log's drawing goes through Hytale's UI builders: check it once, so a break shows at boot.
                try {
                    QuestLogWindow probe = new QuestLogWindow(() -> new QuestLogWindow.Data(java.util.List.of(), java.util.List.of(),
                            java.util.List.of(), k -> k, true));
                    int[] n = UiTranslate.translateCounts(probe.open());
                    questLog("quest log self-check: " + n[0] + " commands, " + n[1] + " bindings");
                } catch (RuntimeException ex) {
                    warn("The Quest Log can't be drawn: " + ex);
                }
                // The dialogue window too, with one open and one greyed answer.
                try {
                    questgenerator.run.Talks.View v = new questgenerator.run.Talks.View("self", "npc", "Self_Check", "self", "line",
                            java.util.List.of(new questgenerator.run.Talks.Option(1, "a", "k", true, null, 0),
                                    new questgenerator.run.Talks.Option(2, "b", null, false, "h", 5)), false, null);
                    int[] n = UiTranslate.translateCounts(new questgenerator.hytale.window.TalkWindow(k -> k, "Self-check", v).open());
                    questLog("dialogue window self-check: " + n[0] + " commands, " + n[1] + " bindings");
                } catch (RuntimeException ex) {
                    warn("The dialogue window can't be drawn: " + ex);
                }
                // The constructor too: its templates read, and a draft from each draws.
                try {
                    questLog("constructor self-check: " + constructors.selfCheck());
                } catch (RuntimeException ex) {
                    warn("The quest constructor can't be drawn: " + ex);
                }
                info(questIds.size() + " quests loaded" + (refused > 0 ? ", " + refused + " refused" : "") + "; " + e.running().size()
                        + " running" + (e.onHold() > 0 ? ", " + e.onHold() + " on hold (their mod isn't loaded)" : "") + ".");
                questLog("boot: " + questIds.size() + " quests, " + e.running().size() + " running");
                HalsMapperPlaces hm = HalsMapperPlaces.find();
                info(hm == null ? "Hal's Mapper's places: not installed." : "Hal's Mapper's places answer: " + hm.summary() + ".");
                // Each quest that can't run here, and why (2026-11-16 playtest, s7.2: a dormant quest showed only in the Quest Log).
                for (String id : questIds) {
                    List<String> why = e.dormant(id);
                    if (!why.isEmpty()) questLog("boot: dormant " + id + ": " + String.join(", ", why));
                }
                for (String p : host.online()) e.playerJoined(p);
                QuestGeneratorApi api = QuestGeneratorApi.get();
                if (api != null && api.occasionSource() != null) e.registerOccasionSource(api.occasionSource());
            });
            ticker = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "questgenerator-tick");
                t.setDaemon(true);
                return t;
            });
            ticker.scheduleAtFixedRate(() -> onWorld(this::tick), 1, 1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            warn("Starting failed: " + e);
            getLogger().atSevere().withCause(e).log("[QuestGenerator] boot");
        }
    }

    /** Reads and checks every mod's quest files. Not on the world thread. */
    private List<ModContent> read() {
        List<ModContent> out = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        int bad = 0;
        List<PackCommands.PackCommand> roots = new ArrayList<>();
        for (QuestFiles.Found f : QuestFiles.find(getDataDirectory(), this::warn)) {
            ModContent c = QuestFiles.load(f);
            out.add(c);
            String commands = f.files().get(PackCommands.FILE);
            if (commands != null) {
                List<String> quests = new ArrayList<>();
                for (Quest q : c.quests().values()) {
                    if (!q.silent()) quests.add(q.fullId());
                }
                PackCommands.Result r = PackCommands.read(f.mod(), commands, quests, c.givers().keySet());
                for (String p : r.problems()) warn(f.where() + ": " + p);
                if (r.command() != null) roots.add(r.command());
            }
            for (Problem p : c.problems()) {
                if (p.refused()) warn(f.where() + ": " + p.line());
                else questLog("check " + f.where() + ": " + p.line());
            }
            for (Quest q : c.quests().values()) ids.add(q.fullId());
            bad += c.refused().size();
            info(f.where() + ": " + c.quests().size() + " quests" + (c.refused().isEmpty() ? "" : ", refused " + c.refused()));
        }
        synchronized (questIds) {
            questIds.clear();
            questIds.addAll(ids);
        }
        refused = bad;
        registerRoots(roots);
        return out;
    }

    // ---- quest packs' own command roots (operators.md, "A quest pack's own commands") -------------------------------

    /** The packs' roots in use, by root. */
    private final Map<String, PackCommands.PackCommand> packCommands = new java.util.concurrent.ConcurrentHashMap<>();
    /** The roots registered with the game by this plugin (a reload only remaps them; a new root waits for a restart). */
    private final java.util.Set<String> registeredRoots = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private QuestCommand questCommand;

    QuestCommand questCommand() {
        return questCommand;
    }

    // ---- the operator's switches (Mod Settings Manager) -----------------------------------------------------------

    private final Settings settings = new Settings();

    Settings settings() {
        return settings;
    }

    /**
     * Mod Settings Manager's live-apply hook (its docs/SIDECAR.md): it has just written {@code config.json}. Every
     * switch takes effect at once.
     */
    public boolean onSettingsChanged(Map<String, Object> changed) {
        settings.read(getDataDirectory(), this::warn);
        questLog("settings changed through Mod Settings Manager: " + changed);
        return true;
    }

    /** An NPC the quests spawned: known to the conversations if its role is a giver's. */
    void knownNpc(String npc, String role) {
        Engine e = engine;
        if (e != null && e.talks().isGiver(role)) conversations.known(npc, role);
    }

    /** A root's pack, or null. */
    PackCommands.PackCommand packCommand(String root) {
        return packCommands.get(root);
    }

    /**
     * Registers each pack's root with the game, once per pack and root. A root the game or another mod already has
     * is refused, with one log line naming who has it; the pack's content stays reachable through {@code /quest}.
     */
    private void registerRoots(List<PackCommands.PackCommand> roots) {
        Map<String, PackCommands.PackCommand> now = new LinkedHashMap<>();
        java.util.Set<String> packs = new java.util.HashSet<>();
        for (PackCommands.PackCommand pc : roots) {
            if (!packs.add(pc.mod())) {
                warn(pc.mod() + ": one command root per pack; /" + pc.root() + " left out");
                continue;
            }
            PackCommands.PackCommand first = now.get(pc.root());
            if (first != null) {
                warn("/" + pc.root() + " is asked for by " + first.mod() + " and " + pc.mod() + ": " + first.mod() + " has it; " + pc.mod() + "'s quests stay under /quest");
                continue;
            }
            if (!registeredRoots.contains(pc.root())) {
                String owner = commandOwner(pc.root());
                if (owner != null) {
                    warn("/" + pc.root() + " (from " + pc.mod() + ") is already " + owner + "'s command: refused; its quests stay under /quest");
                    continue;
                }
                if (engine != null) {
                    // A reload: the game's command list was sent to players already.
                    warn("/" + pc.root() + " (from " + pc.mod() + ") is new since the server started: it's registered at the next restart");
                    continue;
                }
                try {
                    getCommandRegistry().registerCommand(new PackCommand(this, pc.root(), pc.mod()));
                    registeredRoots.add(pc.root());
                } catch (RuntimeException e) {
                    warn("/" + pc.root() + " (from " + pc.mod() + ") couldn't be registered: " + e);
                    continue;
                }
            }
            now.put(pc.root(), pc);
            questLog("command root /" + pc.root() + " for " + pc.mod() + ": " + pc.quests().size() + " quests" + (pc.giver() == null ? "" : ", giver " + pc.giver()));
        }
        packCommands.keySet().retainAll(now.keySet());
        packCommands.putAll(now);
    }

    /** Who already has a command by this name (a plugin's name, or "the game"), or null when it's free. */
    private static String commandOwner(String root) {
        try {
            com.hypixel.hytale.server.core.command.system.CommandManager cm = com.hypixel.hytale.server.core.command.system.CommandManager.get();
            com.hypixel.hytale.server.core.command.system.AbstractCommand c = cm.getCommandRegistration().get(root);
            if (c == null) c = cm.resolveCommand(root);
            if (c == null) return null;
            com.hypixel.hytale.server.core.command.system.CommandOwner o = c.getOwner();
            return o == null || o == cm ? "the game" : o.getName();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Where a pack's giver stands, in words for the player, or null. */
    String giverWhere(String giver, String player) {
        if (giver == null) return null;
        questgenerator.model.Giver g = giver(giver);
        String npc = guide.npc(giver);
        HytaleHost.Pos at = npc == null ? null : HytaleHost.entityPos(npc);
        String role = g == null ? null : g.npc().get("hytale");
        String name = role == null ? null : QuestFiles.translate(null, "server.npcRoles." + role + ".name");
        if (name == null) name = g == null ? giver : g.id();
        if (at == null) return "The " + name + " isn't standing anywhere right now.";
        HytaleHost.Pos me = HytaleHost.entityPos(player);
        long d = me == null ? -1 : Math.round(Math.sqrt(Math.pow(at.x() - me.x(), 2) + Math.pow(at.z() - me.z(), 2)));
        return "The " + name + " stands at " + Math.round(at.x()) + ", " + Math.round(at.y()) + ", " + Math.round(at.z())
                + (d < 0 ? "." : " (" + d + " blocks away).");
    }

    /** A pack's command opens the Quest Log on that pack's quests: its startable ones under Server quests. */
    String openLog(String player, PackCommands.PackCommand pc) {
        java.util.Set<String> mine = java.util.Set.copyOf(pc.quests());
        return openLog(player, QuestLogWindow.Tab.ACTIVE, mine);
    }

    // ---- ticking ------------------------------------------------------------------------------------------

    /** Open Quest Logs, redrawn when their quests change (QuestLogPage.refresh). */
    private final java.util.List<QuestLogPage> openLogs = new java.util.concurrent.CopyOnWriteArrayList<>();
    private long nextLogRefresh;

    void logOpened(QuestLogPage page) {
        openLogs.add(page);
    }

    /** About once a second: drop closed logs, redraw the rest if their quests or steps changed. */
    private void refreshLogs() {
        if (openLogs.isEmpty() || System.currentTimeMillis() < nextLogRefresh) return;
        nextLogRefresh = System.currentTimeMillis() + 1_000;
        for (QuestLogPage p : openLogs) {
            if (p.isClosed()) openLogs.remove(p);
            else p.refresh();
        }
    }

    private void tick() {
        Engine e = engine;
        if (e == null) return;
        for (Runnable r; (r = later.poll()) != null; ) {
            try {
                r.run();
            } catch (RuntimeException ex) {
                warn("A queued signal failed: " + ex);
            }
        }
        try {
            host.sweep();
            conversations.tick(e);
            // Where each player stands, for reach (areas, places, routes).
            for (String p : host.online()) {
                HytaleHost.Pos pos = HytaleHost.entityPos(p);
                if (pos != null) e.event(Event.of("reach", p).at(pos.x(), pos.y(), pos.z()));
            }
            e.tick();
            track(e);
            refreshLogs();
            placePrefabGivers();
            constructors.glowTick();
        } catch (RuntimeException ex) {
            warn("A tick failed: " + ex);
            getLogger().atSevere().withCause(ex).log("[QuestGenerator] tick");
        }
        if (++ticks % SAVE_EVERY == 0) {
            String r = save();
            if (r.startsWith("Couldn't")) warn(r);
        }
    }

    /** Hal's Mapper's searches for givers placed at a prefab (quest-format.md 9, {@code place: prefab}), by giver. */
    private final Map<String, Object> giverSearches = new java.util.HashMap<>();

    /** Places each {@code place: prefab} giver once Hal's Mapper says where its prefab is. */
    private void placePrefabGivers() {
        if (guide.waitingForPrefab.isEmpty()) return;
        HalsMapperPlaces hm = host.halsMapper();
        if (hm == null || !hm.can("prefabs")) return;
        HytaleHost.Pos s = HytaleHost.worldSpawn();
        if (s == null) return;
        for (questgenerator.model.Giver g : guide.waitingForPrefab) {
            Object h = giverSearches.get(g.fullId());
            if (h == null) {
                giverSearches.put(g.fullId(), hm.findPrefabs(s.world(), s.x(), s.y(), s.z(), List.of(g.prefabKind()), 1));
                continue;
            }
            HalsMapperPlaces.Answer a = hm.poll(h);
            if (!a.done()) continue;
            guide.waitingForPrefab.remove(g);
            if (!"ok".equals(a.status()) || a.found().isEmpty()) {
                questLog(g.fullId() + " wasn't placed: Hal's Mapper found no " + g.prefabKind() + " (" + a.status() + ")");
                continue;
            }
            HalsMapperPlaces.Found f = a.found().get(0);
            String r = guide.place(g, new HytaleHost.Pos(f.world(), f.x(), f.y(), f.z()), true);
            conversations.known(guide.npc(g.fullId()), g.npc().get("hytale"));
            questLog(r);
            save();
        }
    }

    /** Brings the tracked quests up to date and mirrors them into each online player's tracker. */
    private void track(Engine e) {
        Map<String, List<QuestLog.Entry>> active = new LinkedHashMap<>();
        Map<String, List<String>> ids = new LinkedHashMap<>();
        for (String p : host.online()) {
            List<QuestLog.Entry> a = QuestLog.active(e, p);
            active.put(p, a);
            ids.put(p, a.stream().map(QuestLog.Entry::quest).toList());
        }
        tracker.update(ids);
        for (Map.Entry<String, List<QuestLog.Entry>> a : active.entrySet()) {
            String p = a.getKey();
            List<questgenerator.hytale.window.TrackerView.Card> cards = new ArrayList<>();
            for (QuestLog.Entry entry : tracker.shown(p, a.getValue())) {
                cards.add(questgenerator.hytale.window.TrackerView.card(entry, key -> HytaleHost.translateFor(p, key)));
            }
            mirror.draw(p, cards);
        }
    }

    questgenerator.run.Tracker tracker() {
        return tracker;
    }

    /** {@code /quest track ...} and the Quest Log's Track button: words for the player. */
    String trackQuest(String player, String quest, boolean on) {
        Engine e = engine;
        if (e == null) return "QuestGenerator is still starting.";
        boolean running = QuestLog.active(e, player).stream().anyMatch(x -> x.quest().equals(quest));
        if (on && !running) return "That quest isn't running for you.";
        tracker.track(player, quest, on);
        Quest q = e.quest(quest);
        String title = q == null ? quest : HytaleHost.translateFor(player, q.title());
        if (!on) return title + " is off the screen (still in your Quest Log).";
        return title + " is on the screen" + (tracker.count(player) == 1 ? " (you track one quest at a time: /quest track count 2 for more)" : "") + ".";
    }

    /** A world's kind from its name: the name without a trailing id ("Portal_Dungeon-1a2b..." is "Portal_Dungeon"). */
    static String worldKind(String name) {
        int dash = name.lastIndexOf('-');
        return dash > 0 && name.length() - dash > 8 ? name.substring(0, dash) : name;
    }

    /**
     * Runs on the default world's thread: at once if already there, unless the entity store is mid-system (an ECS
     * event's handler), where nothing may spawn: then at the world's next task.
     */
    void onWorld(Runnable r) {
        World w = HytaleHost.world();
        Runnable safe = () -> {
            try {
                r.run();
            } catch (RuntimeException e) {
                warn("Failed on the world thread: " + e);
                getLogger().atSevere().withCause(e).log("[QuestGenerator] world thread");
            }
        };
        if (w == null) return;
        if (w.isInThread() && !storeBusy(w)) safe.run();
        else w.execute(safe);
    }

    /**
     * True while the world's entity store is running its systems (no entity may be added then). Hytale marks
     * {@code isProcessing} deprecated but offers nothing in its place; {@code addEntity} still checks the same flag.
     */
    @SuppressWarnings("deprecation")
    static boolean storeBusy(World w) {
        try {
            return w.getEntityStore().getStore().isProcessing();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Runs on the default world's thread and waits for the answer (another mod's call, from any thread). */
    <T> T onWorldAndWait(Supplier<T> work) {
        World w = HytaleHost.world();
        if (w == null) throw new IllegalStateException("no world");
        if (w.isInThread()) return work.get();
        CompletableFuture<T> f = new CompletableFuture<>();
        w.execute(() -> {
            try {
                f.complete(work.get());
            } catch (RuntimeException e) {
                f.completeExceptionally(e);
            }
        });
        try {
            return f.get(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted");
        } catch (ExecutionException e) {
            throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
        } catch (TimeoutException e) {
            throw new IllegalStateException("the world thread didn't answer within 10 seconds");
        }
    }

    /** At the start of the next tick (after what's being handled now has counted). */
    void later(Runnable r) {
        later.add(r);
    }

    void signal(Event e) {
        onWorld(() -> signalNow(e));
    }

    private void signalNow(Event e) {
        if (engine != null) engine.event(e);
    }

    void used(String player, String entity, String role) {
        onWorld(() -> {
            // An author picking "the next NPC I use" isn't talking to it.
            if (constructors.used(player, role)) return;
            if (engine != null) conversations.used(engine, player, entity, role);
        });
    }

    Constructors constructors() {
        return constructors;
    }

    /** Tells the conversations which placed NPC is which giver's role. */
    private void knowGivers(Engine e) {
        for (Map.Entry<String, Guide.Placed> p : guide.all().entrySet()) {
            questgenerator.model.Giver g = e.talks().givers().get(p.getKey());
            if (g != null) conversations.known(p.getValue().npc(), g.npc().get("hytale"));
        }
    }

    /** A giver by full id, or by its local id when only one mod has it. */
    questgenerator.model.Giver giver(String given) {
        Engine e = engine;
        if (e == null) return null;
        Map<String, questgenerator.model.Giver> all = e.talks().givers();
        if (all.containsKey(given)) return all.get(given);
        questgenerator.model.Giver found = null;
        for (questgenerator.model.Giver g : all.values()) {
            if (g.id().equals(given)) {
                if (found != null) return null;
                found = g;
            }
        }
        return found;
    }

    /** {@code /quest giver place <giver> [here]}: at this player's feet, or where it would stand by itself. */
    String giverPlace(String given, String player, boolean here) {
        questgenerator.model.Giver g = giver(given);
        if (g == null) return "No giver " + given + " (or it's in several mods: give its full id).";
        HytaleHost.Pos p;
        if (here) {
            p = player == null ? null : HytaleHost.entityPos(player);
            if (p == null) return "Run it as a player, where the giver should stand.";
        } else {
            HytaleHost.Pos s = HytaleHost.worldSpawn();
            if (s == null) return "There's no world spawn.";
            p = new HytaleHost.Pos(s.world(), s.x() + Guide.OFFSET[0], s.y() + Guide.OFFSET[1], s.z() + Guide.OFFSET[2]);
        }
        conversations.forget(guide.npc(g.fullId()));
        String r = guide.place(g, p, !here);
        conversations.known(guide.npc(g.fullId()), g.npc().get("hytale"));
        questLog("operator " + actor(player) + " placed a giver: " + r);
        save();
        return r;
    }

    String giverRemove(String given, String player) {
        questgenerator.model.Giver g = giver(given);
        String id = g == null ? given : g.fullId();
        conversations.forget(guide.npc(id));
        String r = guide.remove(id, this);
        questLog("operator " + actor(player) + ": " + r);
        save();
        return r;
    }

    /** Opens a player's Quest Log. Returns null when it opened, otherwise why not. */
    String openLog(String player) {
        return openLog(player, QuestLogWindow.Tab.ACTIVE);
    }

    /** Opens a player's Quest Log on a tab (a dialogue's "[more]" opens Server quests or Offered). */
    String openLog(String player, QuestLogWindow.Tab tab) {
        return openLog(player, tab, null);
    }

    /** The same, showing only these quests (a pack's command root), or every quest with {@code only} null. */
    private String openLog(String player, QuestLogWindow.Tab tab, java.util.Set<String> only) {
        PlayerRef p = HytaleHost.player(player);
        if (p == null) return "You aren't online.";
        if (engine == null) return "QuestGenerator is still starting.";
        QuestLogWindow w = new QuestLogWindow(() -> onWorldAndWait(() -> {
            Engine e = engine;
            if (only != null) {
                return new QuestLogWindow.Data(keep(QuestLog.active(e, player), only), keep(QuestLog.completed(e, player), only), List.of(),
                        key -> HytaleHost.translateFor(player, key), host.hintsOn(player), startable(e, player, only),
                        keepOffers(offered(e, player), only),
                        new QuestLogWindow.Tracking(java.util.Set.copyOf(tracker.tracked(player)), tracker.count(player), mirror.broken() ? 0 : tracker.most()),
                        List.of());
            }
            return new QuestLogWindow.Data(QuestLog.active(e, player), QuestLog.completed(e, player), QuestLog.noticed(e, player),
                    key -> HytaleHost.translateFor(player, key), host.hintsOn(player), offers(e, player), offered(e, player),
                    new QuestLogWindow.Tracking(java.util.Set.copyOf(tracker.tracked(player)), tracker.count(player), mirror.broken() ? 0 : tracker.most()),
                    samples(e, player));
        }), new QuestLogWindow.Starter() {
            @Override
            public String start(String quest, String mode) {
                return onWorldAndWait(() -> startFromLog(quest, mode, player));
            }

            @Override
            public String accept(String quest, String mode) {
                return onWorldAndWait(() -> acceptFromLog(quest, mode, player));
            }

            @Override
            public String track(String quest, boolean on) {
                return onWorldAndWait(() -> trackQuest(player, quest, on));
            }

            @Override
            public String count(int n) {
                return onWorldAndWait(() -> "You track up to " + tracker.setCount(player, n) + " on screen.");
            }
        });
        if (only != null) w.hideEmptyTabs();
        w.startOn(tab);
        return QuestLogPage.open(p, w, this) ? null : "You aren't in a world.";
    }

    private static List<QuestLog.Entry> keep(List<QuestLog.Entry> all, java.util.Set<String> only) {
        return all.stream().filter(x -> only.contains(x.quest())).toList();
    }

    private static List<QuestLogWindow.Offer> keepOffers(List<QuestLogWindow.Offer> all, java.util.Set<String> only) {
        return all.stream().filter(x -> only.contains(x.quest())).toList();
    }

    /** A pack's quests that start by command, each with Start (or why not), for its command root's Quest Log. */
    private List<QuestLogWindow.Offer> startable(Engine e, String player, java.util.Set<String> only) {
        List<QuestLogWindow.Offer> out = new ArrayList<>();
        for (String id : questIds()) {
            Quest q = e.quest(id);
            if (q == null || !only.contains(id) || q.silent() || !q.availability().startsBy("command")) continue;
            String why = null;
            List<String> dormant = e.dormant(id);
            if (!dormant.isEmpty()) why = "Not available on this server: " + String.join(", ", dormant) + ".";
            else if (q.isShared()) why = "A quest for everyone together: an operator starts it.";
            else {
                String key = e.unavailable(id, player);
                if (key != null) why = HytaleHost.translateFor(player, key);
            }
            out.add(new QuestLogWindow.Offer(id, q.title(), q.summary(), why, e.availableModes(id, player), e.greyedModes(id, player)));
        }
        return out;
    }

    /** The server's own quests a player can start from the Quest Log (constructor.md section 6). */
    private List<QuestLogWindow.Offer> offers(Engine e, String player) {
        List<QuestLogWindow.Offer> out = new ArrayList<>();
        for (String id : questIds()) {
            Quest q = e.quest(id);
            if (q == null || !questgenerator.construct.Compiler.MOD.equals(q.mod()) || q.id().startsWith("try-") || q.silent()) continue;
            if (!q.availability().startsBy("command")) continue;
            String why = null;
            List<String> dormant = e.dormant(id);
            if (!dormant.isEmpty()) {
                why = "Not available on this server yet: " + String.join(", ", dormant) + ".";
            } else if (q.isShared()) {
                // quest-format.md 3, start: operators get Start, the same as /quest start; others are told.
                why = sharedWhy(e, id, player);
            } else {
                String key = e.unavailable(id, player);
                if (key != null) why = HytaleHost.translateFor(player, key);
            }
            out.add(new QuestLogWindow.Offer(id, q.title(), q.summary(), why, e.availableModes(id, player), e.greyedModes(id, player)));
        }
        return out;
    }

    /** QuestGenerator's own samples (release-1.0.md, "Samples"): the Samples tab, each with Start. */
    private List<QuestLogWindow.Offer> samples(Engine e, String player) {
        List<QuestLogWindow.Offer> out = new ArrayList<>();
        for (String id : questIds()) {
            Quest q = e.quest(id);
            if (!settings.samples) break;
            if (q == null || !SAMPLES_MOD.equals(q.mod()) || !q.id().startsWith("sample-") || q.silent()) continue;
            String why = null;
            List<String> dormant = e.dormant(id);
            if (!dormant.isEmpty()) {
                why = "Not available on this server: " + String.join(", ", dormant) + ".";
            } else if (q.isShared()) {
                // quest-format.md 3, start: operators get Start, the same as /quest start; others are told.
                why = sharedWhy(e, id, player);
            } else {
                String key = e.unavailable(id, player);
                if (key != null) why = HytaleHost.translateFor(player, key);
            }
            out.add(new QuestLogWindow.Offer(id, q.title(), q.summary(), why, e.availableModes(id, player), e.greyedModes(id, player)));
        }
        out.sort(java.util.Comparator.comparing(o -> sampleOrder(o.quest())));
        return out;
    }

    static final String SAMPLES_MOD = "Hledjolf:QuestGenerator";
    /** The samples in release-1.0.md's order, S1 to S10. */
    static final List<String> SAMPLE_ORDER = List.of("gather-and-craft", "break-and-build", "hunt", "treasure", "fight", "explore",
            "talk-and-choose", "weather-and-moon", "noticing", "everyone-together");

    static int sampleOrder(String fullId) {
        int i = SAMPLE_ORDER.indexOf(fullId.substring(fullId.indexOf("/sample-") + "/sample-".length()));
        return i < 0 ? SAMPLE_ORDER.size() : i;
    }

    /** Quests offered to the player ({@code start: offer}, the Offered tab). */
    private List<QuestLogWindow.Offer> offered(Engine e, String player) {
        List<QuestLogWindow.Offer> out = new ArrayList<>();
        for (Quest q : e.offered(player)) {
            out.add(new QuestLogWindow.Offer(q.fullId(), q.title(), q.summary(), null, q.isShared() ? List.of() : e.availableModes(q.fullId(), player), q.isShared() ? Map.of() : e.greyedModes(q.fullId(), player)));
        }
        return out;
    }

    private String acceptFromLog(String quest, String mode, String player) {
        Engine e = engine;
        if (e == null || e.quest(quest) == null) return "That quest isn't loaded any more.";
        try {
            String why = e.accept(quest, player, mode);
            if (why != null) return HytaleHost.translateFor(player, why);
            questLog("quest log: " + HytaleHost.name(player) + " accepted " + quest + (mode == null ? "" : " (" + mode + ")"));
            return null;
        } catch (RuntimeException ex) {
            return "Couldn't accept it: " + ex.getMessage();
        }
    }

    /** Why a quest for everyone has no Start button for this player, or null when they may start it (an operator). */
    private static String sharedWhy(Engine e, String id, String player) {
        if (e.running().stream().anyMatch(r -> r.quest.fullId().equals(id))) return "Running now, for everyone: see the Active tab.";
        return QuestCommand.operator(player) ? null : "An operator starts this one.";
    }

    private String startFromLog(String quest, String mode, String player) {
        Engine e = engine;
        if (e == null || e.quest(quest) == null) return "That quest isn't loaded any more.";
        if (e.quest(quest).isShared()) {
            // For everyone: only an operator, and it starts as /quest start does.
            if (!QuestCommand.operator(player)) return "An operator starts this one.";
            try {
                Instance in = e.start(quest, null, false, mode, null);
                questLog("quest log: operator " + HytaleHost.name(player) + " started " + quest + " for everyone" + (mode == null ? "" : " (" + mode + ")"));
                return in == null ? "It's already running." : null;
            } catch (RuntimeException ex) {
                return "Couldn't start it: " + ex.getMessage();
            }
        }
        String why = e.unavailable(quest, player);
        if (why != null) return HytaleHost.translateFor(player, why);
        try {
            Instance in = e.start(quest, player, false, mode, null);
            questLog("quest log: " + HytaleHost.name(player) + " started " + quest + (mode == null ? "" : " (" + mode + ")"));
            return in == null ? "It's already running." : null;
        } catch (RuntimeException ex) {
            return "Couldn't start it: " + ex.getMessage();
        }
    }

    HytaleHost host() {
        return host;
    }

    void pickedUp(String player, String spawn) {
        onWorld(() -> {
            if (engine != null) engine.pickedUp(player, spawn);
        });
        // Once counted, the stack loses its spawn tag so it stacks like any other (playtest 2026-11-12: 50 apples, 50 slots).
        later(() -> onWorld(() -> HytaleHost.untag(player)));
    }

    Engine engine() {
        return engine;
    }

    List<String> questIds() {
        synchronized (questIds) {
            return List.copyOf(questIds);
        }
    }

    int refusedCount() {
        return refused;
    }

    /** Operators' per-quest reward switches come with Mod Settings Manager's settings; on until then. */
    boolean rewardsOn(Quest q) {
        return true;
    }

    // ---- saving -------------------------------------------------------------------------------------------

    private Path saveFile() {
        return getDataDirectory().resolve("instances.json");
    }

    /** Writes the save (on the world thread, or at shutdown). Returns a line for the operator. */
    String save() {
        Engine e = engine;
        if (e == null) return "Nothing to save yet.";
        Map<String, Object> all = new LinkedHashMap<>(e.save());
        all.put("pendingRemoval", new ArrayList<>(host.pendingRemoval));
        all.put("givers", guide.save());
        all.put("tracking", tracker.save());
        all.put("missedBanners", host.saveLater());
        try {
            Files.createDirectories(getDataDirectory());
            Path tmp = saveFile().resolveSibling("instances.json.tmp");
            Files.writeString(tmp, Json.write(all) + "\n", StandardCharsets.UTF_8);
            Files.move(tmp, saveFile(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return "Saved " + e.running().size() + " running quests" + (e.onHold() > 0 ? " (and " + e.onHold() + " on hold)" : "") + ".";
        } catch (IOException | RuntimeException ex) {
            return "Couldn't save the quests: " + ex.getMessage();
        }
    }

    private Map<String, Object> readSave() {
        Path f = saveFile();
        if (!Files.isRegularFile(f)) return null;
        try {
            return Json.parseObject(Files.readString(f, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            Path bad = f.resolveSibling("instances.json.unreadable");
            try {
                Files.copy(f, bad, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
                // still reported below
            }
            warn("Can't read " + f + " (" + e.getMessage() + "): running quests start over; the file is kept as " + bad.getFileName());
            return null;
        }
    }

    private void restorePending(Map<String, Object> saved) {
        if (saved.get("pendingRemoval") instanceof List<?> l) {
            for (Object o : l) host.pendingRemoval.add(String.valueOf(o));
        }
    }

    /** Reads the quest files again; running instances are saved and restored under the new definitions. */
    String reload() {
        Engine old = engine;
        if (old == null) return "QuestGenerator is still starting.";
        settings.read(getDataDirectory(), this::warn);
        List<ModContent> contents = read();
        Map<String, Object> saved = old.save();
        Engine e = new Engine(host, "hytale", System.nanoTime());
        for (ModContent c : contents) e.add(c);
        constructors.addTests(e);
        List<String> notes = e.restore(Json.parseObject(Json.write(saved)));
        constructors.tidyTests(e);
        for (String n : notes) questLog("reload: " + n);
        e.keepPlaces(old);
        e.keepOccasions(old);
        engine = e;
        for (String placed : guide.ensure(e.talks().givers(), host.pendingRemoval::add)) questLog("reload: " + placed);
        knowGivers(e);
        questLog("reload: " + questIds.size() + " quests, " + e.running().size() + " running");
        return "Reloaded: " + questIds.size() + " quests" + (refused > 0 ? ", " + refused + " refused" : "") + "; " + e.running().size()
                + " running" + (notes.isEmpty() ? "" : "; " + notes.size() + " notes in quests.log") + ".";
    }

    // ---- logs ---------------------------------------------------------------------------------------------

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** Who ran an operator's command, for {@code quests.log}: the player's name, or "console". */
    static String actor(String player) {
        return player == null ? "console" : HytaleHost.name(player);
    }

    /** A line for {@code quests.log} (operators.md, "Logs"). */
    void questLog(String line) {
        String l = LocalDateTime.now().format(STAMP) + " " + line;
        try {
            Files.createDirectories(getDataDirectory());
            Files.writeString(getDataDirectory().resolve("quests.log"), l + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            getLogger().atWarning().log("[QuestGenerator] can't write quests.log: %s", e.getMessage());
        }
        if (Boolean.getBoolean("questgenerator.echo")) System.out.println("QUESTLOG " + l);
    }

    void info(String s) {
        getLogger().atInfo().log("[QuestGenerator] %s", s);
    }

    void warn(String s) {
        getLogger().atWarning().log("[QuestGenerator] %s", s);
    }
}
