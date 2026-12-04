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

    private TalkPage(PlayerRef player, TalkWindow window, QuestGeneratorPlugin plugin, IntConsumer picked) {
        super(player, CustomPageLifetime.CanDismiss, NoEvent.CODEC);
        this.window = window;
        this.plugin = plugin;
        this.picked = picked;
    }

    /** Opens the window for a player, on the player's world thread. Null if the player isn't in a world. */
    static TalkPage open(PlayerRef player, TalkWindow window, QuestGeneratorPlugin plugin, IntConsumer picked) {
        Ref<EntityStore> ref = player.getReference();
        if (ref == null || !ref.isValid()) return null;
        World world = ref.getStore().getExternalData().getWorld();
        TalkPage page = new TalkPage(player, window, plugin, picked);
        Runnable r = () -> {
            Ref<EntityStore> now = player.getReference();
            if (now == null || !now.isValid()) return;
            Store<EntityStore> store = now.getStore();
            Player p = store.getComponent(now, Player.getComponentType());
            if (p != null) p.getPageManager().openCustomPage(now, store, page);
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
        cmd.append(TalkWindow.DOC);
        try {
            UiTranslate.into(window.open(), cmd, events);
        } catch (RuntimeException e) {
            plugin.warn("The dialogue window failed to draw: " + e);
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
        if (ops == null || ops.isEmpty()) return;
        UICommandBuilder cmd = new UICommandBuilder();
        UIEventBuilder ev = new UIEventBuilder();
        UiTranslate.into(ops, cmd, ev);
        sendUpdate(cmd, ev, false);
    }

    void closeNow() {
        if (closed) return;
        closed = true;
        try {
            close();
        } catch (RuntimeException e) {
            plugin.warn("The dialogue window didn't close: " + e);
        }
    }

    @Override
    public void onDismiss(Ref<EntityStore> ref, Store<EntityStore> store) {
        closed = true;
        super.onDismiss(ref, store);
    }
}
