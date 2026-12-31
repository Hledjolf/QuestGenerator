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
import questgenerator.hytale.window.QuestLogWindow;
import questgenerator.hytale.window.UiOps;
import questgenerator.json.Json;

/**
 * The Quest Log as a raw {@code .ui} page (Generous Operator's and CommandDeck's pattern). State and drawing live
 * in {@link QuestLogWindow}; this class builds the page, decodes the client's events and sends the redraws.
 */
final class QuestLogPage extends InteractiveCustomUIPage<QuestLogPage.NoEvent> {
    /** Events are decoded from the raw JSON, so the typed codec is never used. */
    static final class NoEvent {
        static final BuilderCodec<NoEvent> CODEC = BuilderCodec.builder(NoEvent.class, NoEvent::new).build();
    }

    private final QuestLogWindow window;
    private final QuestGeneratorPlugin plugin;
    private volatile boolean closed;

    QuestLogPage(PlayerRef player, QuestLogWindow window, QuestGeneratorPlugin plugin) {
        super(player, CustomPageLifetime.CanDismiss, NoEvent.CODEC);
        this.window = window;
        this.plugin = plugin;
    }

    /** Opens the log for a player, on the player's world thread. False if the player isn't in a world. */
    static boolean open(PlayerRef player, QuestLogWindow window, QuestGeneratorPlugin plugin) {
        Ref<EntityStore> ref = player.getReference();
        if (ref == null || !ref.isValid()) return false;
        World world = ref.getStore().getExternalData().getWorld();
        Runnable r = () -> {
            Ref<EntityStore> now = player.getReference();
            if (now == null || !now.isValid()) return;
            Store<EntityStore> store = now.getStore();
            Player p = store.getComponent(now, Player.getComponentType());
            if (p == null) return;
            QuestLogPage page = new QuestLogPage(player, window, plugin);
            p.getPageManager().openCustomPage(now, store, page);
            plugin.logOpened(page);
        };
        if (world.isInThread()) r.run();
        else world.execute(r);
        return true;
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        cmd.append(QuestLogWindow.DOC);
        try {
            UiTranslate.into(window.open(), cmd, events);
        } catch (RuntimeException e) {
            plugin.warn("The Quest Log failed to draw: " + e);
        }
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, String rawData) {
        String action;
        Map<String, Object> data = new LinkedHashMap<>();
        try {
            if (!(Json.parse(rawData) instanceof Map<?, ?> m)) return;
            for (Map.Entry<?, ?> e : m.entrySet()) data.put(String.valueOf(e.getKey()), e.getValue());
            Object a = data.remove("Action");
            action = a == null ? null : a.toString();
        } catch (RuntimeException bad) {
            plugin.warn("An undecodable Quest Log event: " + rawData);
            return;
        }
        // What it shows is read on the default world's thread: a player in another world gets the answer from the
        // windows thread, so neither world waits for the other.
        plugin.offWorld(() -> {
            try {
                send(window.onEvent(action, data));
            } catch (RuntimeException e) {
                plugin.warn("The Quest Log failed on " + action + ": " + e);
            }
        });
    }

    /** Whether the player closed it (banners show again). */
    boolean isClosed() {
        return closed;
    }

    @Override
    public void onDismiss(Ref<EntityStore> ref, Store<EntityStore> store) {
        closed = true;
        super.onDismiss(ref, store);
    }

    /** A redraw waiting on the windows thread, so they don't pile up. */
    private final java.util.concurrent.atomic.AtomicBoolean redrawing = new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * Redraws if what it shows has changed (default world's thread). A page open in another world is redrawn from
     * the windows thread: its window may be busy there with an event that waits for this thread.
     */
    void refresh() {
        if (closed) return;
        if (!plugin.isHome(playerRef)) {
            if (!redrawing.compareAndSet(false, true)) return;
            plugin.onWindows(() -> {
                try {
                    redrawNow();
                } finally {
                    redrawing.set(false);
                }
            });
            return;
        }
        redrawNow();
    }

    private void redrawNow() {
        if (closed) return;
        try {
            send(window.refresh());
        } catch (RuntimeException e) {
            plugin.warn("The Quest Log failed to redraw: " + e);
        }
    }

    private void send(UiOps ops) {
        Pages.send(playerRef, this, () -> closed, ops);
    }
}
