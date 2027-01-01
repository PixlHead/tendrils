package dev.tendrils.rift;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/** The one portal that a Rift Charm belongs to, and the name of its owner for the tooltip. */
record Attuned(UUID rift, String owner) {
    static final Codec<Attuned> CODEC = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("rift").forGetter(Attuned::rift),
            Codec.STRING.fieldOf("owner").forGetter(Attuned::owner)).apply(i, Attuned::new));
    static final StreamCodec<ByteBuf, Attuned> STREAM_CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, Attuned::rift, ByteBufCodecs.STRING_UTF8, Attuned::owner, Attuned::new);
}
