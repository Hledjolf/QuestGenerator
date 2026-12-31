package questgenerator.hytale;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.IntConsumer;
import questgenerator.hytale.window.TalkWindow;
import questgenerator.hytale.window.UiOps;
import questgenerator.json.Json;

/**
 * The dialogue window as a raw {@code .ui} page (the Quest Log's pattern). State and drawing live in
 * {@link TalkWindow}; this class builds the page, decodes the client's events and sends the redraws.
 */
final class TalkPage extends InteractiveCustomUIPage<TalkPage.NoEvent> {
    static final class NoEvent {
        static final BuilderCodec<NoEvent> CODEC = BuilderCodec.builder(NoEvent.class, NoEvent::new).build();
    }

    private final TalkWindow window;
    private final QuestGeneratorPlugin plugin;
    /** Called with the answer picked ({@link TalkWindow#CLOSE} to close), on the page's thread. */
    private final IntConsumer picked;
    private volatile boolean closed;
    /** Run when the page has closed, or couldn't be opened; it may be run more than once. */
    private final Runnable gone;
    /** When it was opened, and whether the player has been seen to have it: a click came back. */
    private long opened;
    private boolean seen;
    private boolean again;
    /**
     * How soon after opening the client's "closed" is about the page before. A page that's closed and one opened right after it
     * cross with the client's answer to the first, and the game takes that answer for whatever page is open when it comes.
     */
    private static final long CROSSING_MILLIS = 750;

    private TalkPage(PlayerRef player, TalkWindow window, QuestGeneratorPlugin plugin, IntConsumer picked, Runnable gone) {
        super(player, CustomPageLifetime.CanDismiss, NoEvent.CODEC);
        this.window = window;
        this.plugin = plugin;
        this.picked = picked;
        this.gone = gone;
    }

    /** Opens the window for a player, on the player's world thread. Null if the player isn't in a world. */
    static TalkPage open(PlayerRef player, TalkWindow window, QuestGeneratorPlugin plugin, IntConsumer picked) {
        return open(player, window, plugin, picked, () -> { });
    }

    static TalkPage open(PlayerRef player, TalkWindow window, QuestGeneratorPlugin plugin, IntConsumer picked, Runnable gone) {
        Ref<EntityStore> ref = player.getReference();
        if (ref == null || !ref.isValid()) return null;
        World world = ref.getStore().getExternalData().getWorld();
        TalkPage page = new TalkPage(player, window, plugin, picked, gone);
        Runnable r = () -> {
            Ref<EntityStore> now = player.getReference();
            // They may have left, or gone to another world: its thread isn't this one.
            Player p = now == null || !now.isValid() || now.getStore().getExternalData().getWorld() != world ? null
                    : now.getStore().getComponent(now, Player.getComponentType());
            if (p == null) {
                page.closed = true;
                gone.run();
                return;
            }
            page.opened = System.currentTimeMillis();
            p.getPageManager().openCustomPage(now, now.getStore(), page);
        };
        if (world.isInThread()) r.run();
        else world.execute(r);
        return page;
    }

    TalkWindow window() {
        return window;
    }

    boolean isClosed() {
        return closed;
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        cmd.append(window.document());
        try {
            UiTranslate.into(window.open(), cmd, events);
        } catch (RuntimeException e) {
            plugin.warn("The dialogue window failed to draw: " + e);
        }
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, String rawData) {
        seen = true;
        String action;
        Map<String, Object> data = new LinkedHashMap<>();
        try {
            if (!(Json.parse(rawData) instanceof Map<?, ?> m)) return;
            for (Map.Entry<?, ?> e : m.entrySet()) data.put(String.valueOf(e.getKey()), e.getValue());
            Object a = data.remove("Action");
            action = a == null ? null : a.toString();
        } catch (RuntimeException bad) {
            plugin.warn("An undecodable dialogue event: " + rawData);
            return;
        }
        int n = window.onEvent(action, data);
        if (n >= 0) picked.accept(n);
    }

    /** Redraws with what the NPC says now, or closes when there's nothing left to show. */
    void update(UiOps ops) {
        if (closed) return;
        if (window.finished()) {
            closeNow();
            return;
        }
        Pages.send(playerRef, this, () -> closed, ops);
    }

    void closeNow() {
        if (closed) return;
        closed = true;
        try {
            Pages.close(playerRef, this);
        } catch (RuntimeException e) {
            plugin.warn("The dialogue window didn't close: " + e);
        }
    }

    @Override
    public void onDismiss(Ref<EntityStore> ref, Store<EntityStore> store) {
        if (crossed(ref, store)) return;
        closed = true;
        super.onDismiss(ref, store);
        gone.run();
    }

    /**
     * Whether this is the client's answer about the page before (see {@link #CROSSING_MILLIS}); then this one is opened again,
     * once, as the game has already let go of it. Another page over it isn't that: the game lets go of a page before it tells it
     * so, but tells it first when the client closed it.
     */
    private boolean crossed(Ref<EntityStore> ref, Store<EntityStore> store) {
        if (again || seen || closed || System.currentTimeMillis() - opened > CROSSING_MILLIS) return false;
        Player p = store.getComponent(ref, Player.getComponentType());
        if (p == null || p.getPageManager().getCustomPage() != this) return false;
        again = true;
        plugin.questLog("window: opened again for " + HytaleHost.nameOf(playerRef.getUuid().toString()) + ", as the client's answer about the one before had closed it");
        World world = store.getExternalData().getWorld();
        world.execute(() -> {
            Ref<EntityStore> now = playerRef.getReference();
            Player there = now == null || !now.isValid() || now.getStore().getExternalData().getWorld() != world ? null
                    : now.getStore().getComponent(now, Player.getComponentType());
            if (there == null || there.getPageManager().getCustomPage() != null) {
                closed = true;
                gone.run();
                return;
            }
            if (!closed) there.getPageManager().openCustomPage(now, now.getStore(), this);
        });
        return true;
    }
}
