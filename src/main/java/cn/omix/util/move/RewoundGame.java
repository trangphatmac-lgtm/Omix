package cn.omix.util.move;

import cn.omix.util.network.PacketUtil;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.network.packet.c2s.common.CustomPayloadC2SPacket;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;

import java.util.List;
import java.util.Locale;

/** The Rewound v1 location and match lifecycle needed by Flight. Unknown match state forbids self damage. */
final class RewoundGame {
    private static final List<String> CHANNELS = List.of("location", "game_start", "game_finish", "game_rejoin");
    private static final CustomPayload.Id<Message> REGISTER = id("register");
    private String game = "";
    private boolean inGame;
    private long startedAt = -1;

    record Message(Id<Message> id, byte[] bytes) implements CustomPayload {
        @Override public Id<Message> getId() { return id; }
    }

    private static CustomPayload.Id<Message> id(String name) {
        return new CustomPayload.Id<>(Identifier.of("rewound", name));
    }

    private static PacketCodec<PacketByteBuf, Message> codec(CustomPayload.Id<Message> id) {
        return PacketCodec.of((message, buf) -> buf.writeBytes(message.bytes()), buf -> {
            byte[] data = new byte[buf.readableBytes()];
            buf.readBytes(data);
            return new Message(id, data);
        });
    }

    static void register() {
        PayloadTypeRegistry.playC2S().register(REGISTER, codec(REGISTER));
        PayloadTypeRegistry.playS2C().register(id("hello"), codec(id("hello")));
        for (String channel : CHANNELS) PayloadTypeRegistry.playS2C().register(id(channel), codec(id(channel)));
    }

    void reset() {
        inGame = false;
        game = "";
        startedAt = -1;
    }

    boolean inGame() { return inGame; }
    boolean isBedWars() { return game.equals("BEDWARS"); }

    boolean canSelfDamage(long now) {
        return inGame && startedAt >= 0 && !game.equals("PIT") && !game.equals("REPLAY")
                && !game.equals("MAIN") && (!isBedWars() || now - startedAt >= 5000);
    }

    void receive(String address, Message message, long now) {
        if (address == null) return;
        String host = address.split(":", 2)[0].toLowerCase(Locale.ROOT);
        if (!host.equals("rewound.cc") && !host.endsWith(".rewound.cc")) return;
        String channel = message.id().id().getPath();
        if (channel.equals("hello")) {
            reset();
            sendRegistration();
            return;
        }
        var buf = new PacketByteBuf(Unpooled.wrappedBuffer(message.bytes()));
        try {
            if (!buf.readBoolean() || buf.readVarInt() != 1) return;
            if (channel.equals("location")) {
                buf.readString();
                String type = buf.readBoolean() ? buf.readString() : "";
                String lobby = buf.readBoolean() ? buf.readString() : null;
                String mode = buf.readBoolean() ? buf.readString() : null;
                if (buf.readBoolean()) buf.readString();
                game = Formatting.strip(type).replace(" ", "").toUpperCase(Locale.ROOT);
                if (mode != null || lobby != null) inGame = mode != null;
                if (!inGame) startedAt = -1;
            } else {
                for (int i = 0; i < 4; i++) buf.readString();
                if (channel.equals("game_finish")) startedAt = -1;
                else if (startedAt < 0) startedAt = now;
            }
        } catch (RuntimeException invalidPayload) {
            reset();
        } finally {
            buf.release();
        }
    }

    private void sendRegistration() {
        var buf = new PacketByteBuf(Unpooled.buffer());
        try {
            buf.writeByte(1);
            buf.writeVarInt(CHANNELS.size());
            for (String name : CHANNELS) {
                buf.writeString("rewound:" + name);
                buf.writeVarInt(1);
            }
            byte[] bytes = new byte[buf.readableBytes()];
            buf.readBytes(bytes);
            PacketUtil.sendPacket(new CustomPayloadC2SPacket(new Message(REGISTER, bytes)));
        } finally {
            buf.release();
        }
    }
}
