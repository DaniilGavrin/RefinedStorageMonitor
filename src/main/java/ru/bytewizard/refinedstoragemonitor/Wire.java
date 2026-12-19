package ru.bytewizard.refinedstoragemonitor;

import java.util.function.Consumer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public final class Wire {
    static final int LIMIT = 900_000;
    static Consumer<Frame> receiver = f -> {};
    private static ResourceLocation key(String path) {
        return ResourceLocation.fromNamespaceAndPath(RefinedStorageMonitor.MODID,path);
    }
    record Frame(boolean open, byte[] data, byte[] personal) implements CustomPacketPayload {
        private static final int PERSONAL_LIMIT = 80_000;
        // Never put this data in the shared network cache or JSON exports.
        Frame forViewer(ServerPlayer player) {
            var account = Monitor.account(player.getUUID());
            if (account == null) return this;
            var bytes = RefinedStorageMonitor.JSON.toJson(account).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return bytes.length > PERSONAL_LIMIT ? this : new Frame(open,data,bytes);
        }
        static final Type<Frame> TYPE = new Type<>(key("frame"));
        static final StreamCodec<RegistryFriendlyByteBuf,Frame> CODEC = StreamCodec.of(
                (buf,f) -> { buf.writeBoolean(f.open); buf.writeByteArray(f.data); buf.writeByteArray(f.personal); },
                buf -> new Frame(buf.readBoolean(),buf.readByteArray(LIMIT),buf.readByteArray(PERSONAL_LIMIT)));
        public Type<Frame> type() { return TYPE; }
    }
    record Select(int id) implements CustomPacketPayload {
        static final Type<Select> TYPE = new Type<>(key("select"));
        static final StreamCodec<RegistryFriendlyByteBuf,Select> CODEC = StreamCodec.of(
                (buf,s) -> buf.writeVarInt(s.id),buf -> new Select(buf.readVarInt()));
        public Type<Select> type() { return TYPE; }
    }
    static void register(RegisterPayloadHandlersEvent event) {
        var r = event.registrar("2");
        r.playToClient(Frame.TYPE,Frame.CODEC,(p,ctx) -> ctx.enqueueWork(() -> receiver.accept(p)));
        r.playToServer(Select.TYPE,Select.CODEC,(p,ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer player) RefinedStorageMonitor.select(player,p.id);
        }));
    }
}
