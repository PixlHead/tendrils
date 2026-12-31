package dev.tendrils.rift;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * The only player who can use a Rift Key that came back from a broken portal. Otherwise friends
 * could pass one key around, and one evening of work would open everyone's portal.
 */
record KeyOwner(UUID id, String name) {
    static final Codec<KeyOwner> CODEC = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("id").forGetter(KeyOwner::id),
            Codec.STRING.fieldOf("name").forGetter(KeyOwner::name)).apply(i, KeyOwner::new));
    static final StreamCodec<ByteBuf, KeyOwner> STREAM_CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, KeyOwner::id, ByteBufCodecs.STRING_UTF8, KeyOwner::name, KeyOwner::new);

    /** Null if anyone can use this key. */
    static KeyOwner of(ItemStack key) {
        return key.get(RiftContent.KEY_OWNER.get());
    }

    static boolean locks(ItemStack key, Player player) {
        KeyOwner owner = of(key);
        return owner != null && !owner.id.equals(player.getUUID());
    }

    ItemStack key() {
        ItemStack key = new ItemStack(RiftContent.RIFT_KEY.get());
        key.set(RiftContent.KEY_OWNER.get(), this);
        return key;
    }
}
