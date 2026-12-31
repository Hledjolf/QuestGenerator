package questgenerator.hytale;

import questgenerator.run.Pos;
import com.hypixel.hytale.server.core.Message;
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
import questgenerator.run.Engine;
import questgenerator.run.Instance;
import questgenerator.hytale.window.QuestLogWindow;
import questgenerator.run.Event;
import questgenerator.run.QuestLog;
import questgenerator.run.Starts;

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
    /** CommandDeck's event bus, or null when this CommandDeck has none. */
    private volatile EventBus bus;
    /** The core's host: every quest decision; {@link #host} only reads and acts on the game. */
    private volatile questgenerator.run.Director director;
    private final Conversations conversations = new Conversations(this);
    private final Offerings offerings = new Offerings(this);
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
    /** The longest a chat line waits to hear whether a quest is waiting for it. */
    static final long CHAT_WAIT_MILLIS = 500;

    @Override
    protected void setup() {
        QuestLogWindow.names = HytaleHost::nameOf;
        Signals.register(this);
        // Generous Operator's quest-item slot: it has set up before us, since we require it.
        if (QuestItemSlot.register()) info("registered as Generous Operator's quest-item source");
        else getLogger().atWarning().log("[QuestGenerator] Generous Operator refused the quest-item source (not set up, or older than 1.1)");
        // Its quest-progress slot (its Quests tab) is from 1.3; an older one simply isn't offered it.
        if (QuestProgressSlot.register()) info("registered as Generous Operator's quest-progress source (its Quests tab)");
        // CommandDeck has set up before us too: quests' events on its bus, and conditions about quests in its library.
        bus = EventBus.register(this::info, this::warn);
        QuestConditions.register(this, this::warn);
        // The API is published now, so mods that set up after us (a calendar's occasion source) can register before
        // the quests have booted; calls wait for the engine (an empty answer before it), registrations are kept.
        QuestGeneratorApi.publish(() -> engine, new QuestGeneratorApi.Runner() {
            @Override
            public <T> T call(Supplier<T> work) {
                if (engine == null) return work.get();
                // From another world's thread the call is answered there: waiting for the default world could hold
                // both worlds still (one may be waiting for the other). The answer is read while the quests may be
                // changing, so a read that trips over a change is tried once more.
                if (Elsewhere.onAnotherWorld()) {
                    try {
                        return work.get();
                    } catch (java.util.ConcurrentModificationException e) {
                        return work.get();
                    }
                }
                return onWorldAndWait(work);
            }

            @Override
            public void post(Runnable work) {
                if (engine != null && Elsewhere.onAnotherWorld()) afterwards(work);
                else call(() -> {
                    work.run();
                    return null;
                });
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
                com.hypixel.hytale.server.core.HytaleServer.get().getTaskScheduler().schedule(() -> onWorld(() -> {
                    mirror.forget(id);
                    if (engine != null && HytaleHost.player(id) != null) {
                        director.tellMissed(id);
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
            Elsewhere.forget(id);
            onWorld(() -> {
                constructors.left(id);
                mirror.forget(id);
                if (engine != null) engine.playerLeft(id);
            });
        });
        // Chat is async: read it here, count it on the world thread (hytale.md, "said").
        getEventRegistry().<String, PlayerChatEvent>registerAsyncGlobal(PlayerChatEvent.class, f -> f.thenCompose(e -> {
            if (e.isCancelled() || e.getSender() == null || engine == null || HytaleHost.world() == null) return CompletableFuture.completedFuture(e);
            String id = e.getSender().getUuid().toString();
            String text = e.getContent();
            // An answer's number goes to the conversation, not to everyone's chat.
            boolean pick = conversations.isNumberPick(id, text);
            if (pick) e.setCancelled(true);
            // Nor does an answer one of their quests is waiting for; only the world's thread knows, so the line waits for it.
            CompletableFuture<PlayerChatEvent> decided = new CompletableFuture<>();
            onWorld(() -> {
                Event said = null;
                try {
                    if (!pick) {
                        Pos p = HytaleHost.posOf(id);
                        Event ev = Event.of("speak", id).saying(text);
                        said = p == null ? ev : ev.at(p.x(), p.y(), p.z());
                        if (engine != null && !decided.isDone() && questgenerator.run.Recover.awaits(engine, said)) {
                            e.setCancelled(true);
                            PlayerRef me = HytaleHost.player(id);
                            if (me != null) me.sendMessage(Message.raw(HytaleHost.translateFor(id, "questgenerator.log.said").replace("{text}", text)).color("#9a9a9a"));
                        }
                    }
                } finally {
                    decided.completeAsync(() -> e);
                }
                if (engine == null) return;
                if (said != null) signalNow(said);
                conversations.chat(engine, id, text);
            });
            // A world too busy to answer doesn't hold up chat.
            return decided.completeOnTimeout(e, CHAT_WAIT_MILLIS, TimeUnit.MILLISECONDS);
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
        QuestProgressSlot.unregister();
        if (ticker != null) ticker.shutdownNow();
        windows.shutdownNow();
        if (director != null) director.stopping();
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
            // A little later (at boot Generous Operator's catalogs may not be read yet):
            if (rewards != null) com.hypixel.hytale.server.core.HytaleServer.get().getTaskScheduler().schedule(() -> {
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
                onWorld(() -> {
                    if (engine != null) for (String l : starts(engine).excessiveShowcase(questIds(), rewards::zone)) questLog("check " + l);
                });
            }, 20, TimeUnit.SECONDS);
            List<ModContent> contents = read();
            Map<String, Object> saved = readSave();
            host = new HytaleHost(this, rewards);
            director = new questgenerator.run.Director(host);
            onWorld(() -> {
                Engine e = new Engine(director, "hytale", System.nanoTime());
                director.attach(e);
                for (ModContent c : contents) e.add(c);
                for (String n : constructors.addTests(e)) questLog("restore: " + n);
                if (saved != null) {
                    for (String n : e.restore(saved)) questLog("restore: " + n);
                    restorePending(saved);
                    guide.restore(saved);
                    tracker.restore(saved.get("tracking"));
                    director.restoreMissed(saved.get("missedBanners"));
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
                    UiTranslate.translateCounts(questgenerator.hytale.window.TalkWindow.offer("Self-check", v).open());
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
                SpellCrafterCasts spells = host.spellCrafter();
                info(spells == null ? "SpellCrafter's casts: not reported (cast objectives are dormant)." : "SpellCrafter's casts: listening (API " + spells.version() + ").");
                CustomAffordancesVerbs verbs = host.affordances();
                info(verbs == null ? "CustomAffordances' verbs: not installed (perform objectives are dormant)." : "CustomAffordances' verbs: listening (API " + verbs.version() + ").");
                info(HearsayOffers.register(() -> engine != null, offerings::open));
                info("CommandDeck's loot rules: " + (host.loot() == null ? "not here (they came in 1.4.1): steps' drops are dormant." : "here."));
                // Each quest that can't run here, and why (2026-11-16 playtest, s7.2: a dormant quest showed only in the Quest Log).
                for (String line : starts(e).dormantLines(questIds())) questLog("boot: " + line);
                String off = starts(e).showcaseOffLine(questIds());
                if (off != null) questLog("boot: " + off);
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
            ticker.scheduleAtFixedRate(() -> onWorld(() -> {
                HytaleHost h = host;
                if (h != null) h.ownerPickups(HytaleHost.world());
            }), 250, 250, TimeUnit.MILLISECONDS);
            // Players and NPCs in the other worlds, written down on their own worlds' threads (Elsewhere).
            ticker.scheduleAtFixedRate(() -> Elsewhere.sweep(host), 200, 250, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            warn("Starting failed: " + e);
            getLogger().atSevere().withCause(e).log("[QuestGenerator] boot");
        }
    }

    /**
     * CommandDeck's check of a condition, as it runs here: only a condition that doesn't fit its type's rules counts (one
     * whose mod registers its type later, or isn't installed, is for the dormancy check). Nothing without CommandDeck.
     */
    private static questgenerator.check.SharedConditions.Rules deckRules() {
        return json -> {
            List<questgenerator.check.SharedConditions.Fault> out = new ArrayList<>();
            try {
                hledjolf.conditions.api.Conditions lib = hledjolf.conditions.api.Conditions.lookup();
                if (lib == null) return out;
                for (hledjolf.conditions.api.Problem p : lib.validate(json)) {
                    String code = p.code().name();
                    if ("INVALID".equals(code) || "WRONG_GAME".equals(code)) out.add(new questgenerator.check.SharedConditions.Fault(p.pointer(), p.message()));
                }
            } catch (RuntimeException | LinkageError e) {
                // An older CommandDeck, or none: nothing to say.
            }
            return out;
        };
    }

    /** The test server's playtest index, read with the quest files; null on a server that has none. */
    private volatile questgenerator.run.PlaytestIndex playtestIndex;
    /** Every plugin's playtest plans now, as {@code <mod>/<plan id>}; null before the first read. */
    private volatile java.util.Set<String> shippedPlans;

    /** Where Hal's Test Server's update writes the playtest index: the server's own folder. */
    private Path playtestIndexFile() {
        return getDataDirectory().toAbsolutePath().resolve("../../playtest-index.json").normalize();
    }

    /** Reads the playtest index, if the server has one (a test server); logs what it found. */
    private void readPlaytestIndex() {
        Path f = playtestIndexFile();
        if (!Files.isRegularFile(f)) {
            playtestIndex = null;
            return;
        }
        try {
            playtestIndex = questgenerator.run.PlaytestIndex.parse(Files.readString(f, StandardCharsets.UTF_8));
            questLog("playtest index: " + playtestIndex.entries().size() + " quests in plans here (" + f.getFileName() + ")");
        } catch (IOException | IllegalArgumentException e) {
            playtestIndex = null;
            warn("The playtest index " + f + " can't be read (" + e.getMessage() + "): the playtest tabs list what they would without one.");
        }
    }

    /** Reads and checks every mod's quest files. Not on the world thread. */
    private List<ModContent> read() {
        readPlaytestIndex();
        List<ModContent> out = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        int bad = 0;
        List<PackCommands.PackCommand> roots = new ArrayList<>();
        List<QuestFiles.Found> found = QuestFiles.find(getDataDirectory(), this::warn, this::questLog);
        // The constructor's templates are sidecars too (any mod's questgenerator.templates files).
        if (constructors != null) constructors.setTemplates(Constructors.readTemplates(found, this::warn));
        // Which roles are wild creatures (hytale:creature): every mod's creatures/*.json, added up.
        java.util.Map<String, java.util.Map<String, String>> byMod = new java.util.LinkedHashMap<>();
        for (QuestFiles.Found f : found) byMod.put(f.mod(), f.files());
        questgenerator.load.Creatures cr = questgenerator.load.Creatures.read(HytaleHost.GAME, byMod, this::warn);
        HytaleHost.creatures = cr;
        shippedPlans = QuestFiles.plans();
        questLog("creatures: " + CreatureList.summary(cr) + CreatureList.counted(cr));
        for (QuestFiles.Found f : found) {
            ModContent c = QuestFiles.load(f);
            out.add(c);
            String commands = f.files().get(PackCommands.FILE);
            if (commands != null) {
                PackCommands.Result r = PackCommands.read(f.mod(), commands, c.listedQuestIds(), c.givers().keySet());
                for (String p : r.problems()) warn(f.where() + ": " + p);
                if (r.command() != null) roots.add(r.command());
            }
            for (String p : c.refusalLines()) warn(f.where() + ": " + p);
            for (String p : c.checkLines()) questLog("check " + f.where() + ": " + p);
            for (questgenerator.check.SharedConditions.Finding k : questgenerator.check.SharedConditions.check(c.quests().values(), deckRules())) {
                String line = k.text() + ": CommandDeck can't answer it, so the condition is never true";
                warn(f.where() + ": " + line);
                questLog("check " + f.where() + ": " + line);
            }
            ids.addAll(c.questIds());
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
        Pos at = npc == null ? null : HytaleHost.posOf(npc);
        String role = g == null ? null : g.npc().get("hytale");
        String name = role == null ? null : QuestFiles.translate(null, "server.npcRoles." + role + ".name");
        if (name == null) name = g == null ? giver : g.id();
        if (at == null) return "The " + name + " isn't standing anywhere right now.";
        Pos me = HytaleHost.posOf(player);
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
            director.sweep();
            conversations.tick(e);
            offerings.tick();
            // Where each player stands, for reach (areas, places, routes).
            for (String p : host.online()) {
                Pos pos = HytaleHost.posOf(p);
                if (pos != null) e.event(Event.of("reach", p).at(pos.x(), pos.y(), pos.z()).in(pos.world()));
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
        Pos s = HytaleHost.spawnPoint();
        if (s == null) return;
        for (questgenerator.model.Giver g : guide.waitingForPrefab) {
            Object h = giverSearches.get(g.fullId());
            if (h == null) {
                giverSearches.put(g.fullId(), hm.findPrefabs(s.world(), s.x(), s.y(), s.z(), List.of(g.prefabKind()), 1));
                continue;
            }
            questgenerator.run.Mapper.Answer a = hm.poll(h);
            if (!a.done()) continue;
            guide.waitingForPrefab.remove(g);
            if (!"ok".equals(a.status()) || a.found().isEmpty()) {
                questLog(g.fullId() + " wasn't placed: Hal's Mapper found no " + g.prefabKind() + " (" + a.status() + ")");
                continue;
            }
            questgenerator.run.Mapper.Found f = a.found().get(0);
            String r = guide.place(g, new Pos(f.world(), f.x(), f.y(), f.z()), true, host.pendingRemoval::add);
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
        String key = e.titleKey(quest);
        String title = key == null ? quest : HytaleHost.translateFor(player, key);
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
        // Handed over from another world's thread (a player there used an NPC, picked something up): that world
        // writes down its players first, so the quests read what they hold now.
        World from = w == null || w.isInThread() ? null : Elsewhere.current();
        if (from != null) Elsewhere.look(from);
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

    /**
     * Runs on the default world's thread and waits for the answer: from the default world's thread itself, or from
     * a thread that isn't any world's. Never from another world's thread, which would stand still while it waits
     * and could hold the default world still too: that's refused at once ({@link #offWorld} moves such work).
     */
    <T> T onWorldAndWait(Supplier<T> work) {
        World w = HytaleHost.world();
        if (w == null) throw new IllegalStateException("no world");
        if (w.isInThread()) return work.get();
        if (Elsewhere.current() != null) throw new IllegalStateException("asked from another world's thread, which mustn't wait for the default world");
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

    /** Whether a player is in the default world (their windows' work is done on its thread). */
    boolean isHome(PlayerRef p) {
        World w = Elsewhere.worldOf(p == null ? null : p.getReference());
        return w == null || w == HytaleHost.world();
    }

    /** Window work (the Quest Log's, the constructor's), on a thread that may wait for the default world. */
    private final java.util.concurrent.ExecutorService windows = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "questgenerator-windows");
        t.setDaemon(true);
        return t;
    });

    /**
     * Runs work that waits for the default world: here on the default world's thread or a thread that's no world's,
     * otherwise (a window event from a player in another world) on the windows thread, so no world waits.
     */
    void offWorld(Runnable r) {
        Runnable safe = () -> {
            try {
                r.run();
            } catch (RuntimeException e) {
                warn("Failed off the world thread: " + e);
            }
        };
        World c = Elsewhere.current();
        if (c == null || c == HytaleHost.world()) safe.run();
        else windows.execute(safe);
    }

    /** Always on the windows thread (work that waits for the default world, asked from the default world's own). */
    void onWindows(Runnable r) {
        windows.execute(() -> {
            try {
                r.run();
            } catch (RuntimeException e) {
                warn("Failed off the world thread: " + e);
            }
        });
    }

    /** On the default world's thread, always as its next task: after what's being handled now, whoever is handling it. */
    void afterwards(Runnable r) {
        World w = HytaleHost.world();
        if (w != null) w.execute(() -> onWorld(r));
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
        return e == null ? null : e.talks().giver(given);
    }

    /** {@code /quest giver place <giver> [here]}: at this player's feet, or where it would stand by itself. */
    String giverPlace(String given, String player, boolean here) {
        questgenerator.model.Giver g = giver(given);
        if (g == null) return "No giver " + given + " (or it's in several mods: give its full id).";
        Pos p;
        if (here) {
            p = player == null ? null : HytaleHost.posOf(player);
            if (p == null) return "Run it as a player, where the giver should stand.";
        } else {
            Pos s = HytaleHost.spawnPoint();
            if (s == null) return "There's no world spawn.";
            p = new Pos(s.world(), s.x() + Guide.OFFSET[0], s.y() + Guide.OFFSET[1], s.z() + Guide.OFFSET[2]);
        }
        String old = guide.npc(g.fullId());
        conversations.forget(old);
        World to = HytaleHost.worldNamed(p.world());
        if (to == null) return "There's no world " + p.world() + " to place it in.";
        if (to != HytaleHost.world() || host.block(p.world(), (int) Math.floor(p.x()), (int) Math.floor(p.y()), (int) Math.floor(p.z())) == null) {
            // Another world's NPC is spawned on that world's thread, and one where nobody is once its ground has loaded;
            // what's recorded is written back on this one.
            Pos at = p;
            Afar.whenLoaded(to, p.x(), p.y(), p.z(), () -> {
                String r = guide.place(g, at, !here, host.pendingRemoval::add);
                String npc = guide.npc(g.fullId());
                afterwards(() -> {
                    conversations.known(npc, g.npc().get("hytale"));
                    questLog("operator " + actor(player) + " placed a giver in " + at.world() + ": " + r);
                    save();
                    PlayerRef me = player == null ? null : HytaleHost.player(player);
                    if (me != null) me.sendMessage(Message.raw(r));
                });
            });
            return "Placing " + g.fullId() + " in " + p.world() + ".";
        }
        String r = guide.place(g, p, !here, host.pendingRemoval::add);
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
            if (e == null) throw new IllegalStateException("QuestGenerator is reloading");
            if (only != null) {
                Starts st = starts(e);
                return new QuestLogWindow.Data(keep(QuestLog.active(e, player), only), keep(QuestLog.completed(e, player), only), List.of(),
                        key -> HytaleHost.translateFor(player, key), director.hintsOn(player), offers(st.startable(questIds(), player, only)),
                        keepOffers(offers(st.offered(player)), only),
                        new QuestLogWindow.Tracking(java.util.Set.copyOf(tracker.tracked(player)), tracker.count(player), mirror.broken() ? 0 : tracker.most()),
                        offers(st.showcase(questIds(), player, only)));
            }
            Starts st = starts(e);
            return new QuestLogWindow.Data(QuestLog.active(e, player), QuestLog.completed(e, player), QuestLog.noticed(e, player),
                    key -> HytaleHost.translateFor(player, key), director.hintsOn(player), offers(st.serverQuests(questIds(), player)), offers(st.offered(player)),
                    new QuestLogWindow.Tracking(java.util.Set.copyOf(tracker.tracked(player)), tracker.count(player), mirror.broken() ? 0 : tracker.most()),
                    offers(st.showcase(questIds(), player, null)), offers(st.playtests(questIds(), player)), offers(st.opPlaytests(player)),
                    supports());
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
            public String again(String quest, String mode) {
                return onWorldAndWait(() -> {
                    if (engine == null) return "That quest isn't loaded any more.";
                    Starts.Outcome o = starts(engine).again(quest, mode, player, HytaleHost.nameOf(player));
                    if (o.log() != null) questLog(o.log());
                    return o.why();
                });
            }

            @Override
            public String startOver(String quest) {
                return onWorldAndWait(() -> {
                    if (engine == null) return "That quest isn't loaded any more.";
                    Starts.Outcome o = starts(engine).startOver(quest, player, HytaleHost.nameOf(player));
                    if (o.log() != null) questLog(o.log());
                    return o.why();
                });
            }

            @Override
            public String lost(String quest, String item) {
                return onWorldAndWait(() -> engine == null ? "That quest isn't loaded any more." : starts(engine).lost(quest, item, player));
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
        // The first draw's contents are read here, on the quests' thread; the page opens on the player's world's.
        // From another world's thread (a command typed there) this is the default world's next task.
        onWorld(() -> {
            if (engine == null) return;
            try {
                w.prime(w.read());
            } catch (RuntimeException ex) {
                warn("The Quest Log couldn't be read: " + ex);
                return;
            }
            if (!QuestLogPage.open(p, w, this)) questLog("Quest Log: " + HytaleHost.nameOf(player) + " isn't in a world");
        });
        return null;
    }

    private static List<QuestLog.Entry> keep(List<QuestLog.Entry> all, java.util.Set<String> only) {
        return all.stream().filter(x -> only.contains(x.quest())).toList();
    }

    private static List<QuestLogWindow.Offer> keepOffers(List<QuestLogWindow.Offer> all, java.util.Set<String> only) {
        return all.stream().filter(x -> only.contains(x.quest())).toList();
    }

    /** The core's rules for starting quests from the Quest Log. */
    Starts starts(Engine e) {
        java.util.Set<String> plans = shippedPlans;
        return new Starts(e, QuestCommand::operator, HytaleHost::translateFor, playtestIndex).withPlans((mod, plan) -> plans == null || plans.contains(mod + "/" + plan));
    }

    /** The plans a quest supports, by title, from the playtest index (none without one). */
    private java.util.function.Function<String, List<String>> supports() {
        questgenerator.run.PlaytestIndex index = playtestIndex;
        return index == null ? q -> List.of() : index::titles;
    }

    /** The core's offers, as the window draws them. */
    private static List<QuestLogWindow.Offer> offers(List<Starts.Offer> from) {
        List<QuestLogWindow.Offer> out = new ArrayList<>();
        for (Starts.Offer o : from) out.add(new QuestLogWindow.Offer(o.quest(), o.title(), o.summary(), o.why(), o.modes(), o.greyed(), o.group(), o.with(), o.running(), o.played()));
        return out;
    }

    private String acceptFromLog(String quest, String mode, String player) {
        Engine e = engine;
        if (e == null) return "That quest isn't loaded any more.";
        Starts.Outcome o = starts(e).accept(quest, mode, player, HytaleHost.nameOf(player));
        if (o.log() != null) questLog(o.log());
        return o.why();
    }

    private String startFromLog(String quest, String mode, String player) {
        Engine e = engine;
        if (e == null) return "That quest isn't loaded any more.";
        Starts.Outcome o = starts(e).start(quest, mode, player, HytaleHost.nameOf(player));
        if (o.log() != null) questLog(o.log());
        return o.why();
    }

    EventBus bus() {
        return bus;
    }

    HytaleHost host() {
        return host;
    }

    questgenerator.run.Director director() {
        return director;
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
        all.put("pendingRoles", new java.util.TreeMap<>(host.pendingRoles));
        all.put("givers", guide.save());
        all.put("tracking", tracker.save());
        all.put("missedBanners", director.saveMissed());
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
        if (saved.get("pendingRoles") instanceof Map<?, ?> m) m.forEach((npc, role) -> host.pendingRoles.put(String.valueOf(npc), String.valueOf(role)));
    }

    /** Reads the quest files again; running instances are saved and restored under the new definitions. */
    String reload() {
        Engine old = engine;
        if (old == null) return "QuestGenerator is still starting.";
        settings.read(getDataDirectory(), this::warn);
        List<ModContent> contents = read();
        Map<String, Object> saved = old.save();
        Engine e = new Engine(director, "hytale", System.nanoTime());
        director.attach(e);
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
        return player == null ? "console" : HytaleHost.nameOf(player);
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
