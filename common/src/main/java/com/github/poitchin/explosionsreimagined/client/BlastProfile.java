package com.github.poitchin.explosionsreimagined.client;

import com.github.poitchin.explosionsreimagined.ExplosionsReimagined;
import com.github.poitchin.explosionsreimagined.blast.Cause;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.util.ExtraCodecs;

/**
 * The character of one kind of explosion: how it looks, sounds and feels. From {@code assets/<namespace>/blast_profiles},
 * so a resource pack can change them, and another mod can bring its own. Plain numbers are shares of the ordinary blast,
 * which is TNT's, and everything may be left out. Nothing here changes what an explosion does.
 */
public record BlastProfile(When when, Fire fire, Embers embers, Smoke smoke, float dust, Flash flash, Wave shockwave, Sound sound, float shake,
    InWater water) {
    private static final Codec<Float> SHARE = Codec.floatRange(0.0F, 4.0F);
    private static final Codec<Float> SOME = Codec.floatRange(0.1F, 4.0F);

    private static MapCodec<Float> share(String name) {
        return SHARE.optionalFieldOf(name, 1.0F);
    }

    private static MapCodec<Float> some(String name) {
        return SOME.optionalFieldOf(name, 1.0F);
    }

    private static MapCodec<Integer> rgb(String name, int usually) {
        return ExtraCodecs.STRING_RGB_COLOR.xmap(c -> c & 0xFFFFFF, c -> c | 0xFF000000).optionalFieldOf(name, usually);
    }

    private static Codec<List<ExtraCodecs.TagOrElementLocation>> ids() {
        return ExtraCodecs.compactListCodec(ExtraCodecs.TAG_OR_ELEMENT_ID);
    }

    /**
     * Which explosions it is for. Every part given must fit; of a list, one is enough. With nothing given it fits all.
     *
     * @param entity  entity types, or tags of them with a #
     * @param block   blocks, likewise
     * @param damage  damage types
     * @param charged whether it is a charged creeper
     * @param fire    whether it leaves fire
     */
    public record When(List<ExtraCodecs.TagOrElementLocation> entity, List<ExtraCodecs.TagOrElementLocation> block, List<Identifier> damage,
        Optional<Boolean> charged, Optional<Boolean> fire) {
        static final When ALWAYS = new When(List.of(), List.of(), List.of(), Optional.empty(), Optional.empty());
        static final Codec<When> CODEC = RecordCodecBuilder.create(i -> i.group(
            ids().optionalFieldOf("entity", List.of()).forGetter(When::entity),
            ids().optionalFieldOf("block", List.of()).forGetter(When::block),
            ExtraCodecs.compactListCodec(Identifier.CODEC).optionalFieldOf("damage", List.of()).forGetter(When::damage),
            Codec.BOOL.optionalFieldOf("charged").forGetter(When::charged),
            Codec.BOOL.optionalFieldOf("fire").forGetter(When::fire)
        ).apply(i, When::new));

        /** How many things it asks for: the profile that fits most closely is the one used. */
        int closeness() {
            return (this.entity.isEmpty() ? 0 : 1) + (this.block.isEmpty() ? 0 : 1) + (this.damage.isEmpty() ? 0 : 1)
                + (this.charged.isPresent() ? 1 : 0) + (this.fire.isPresent() ? 1 : 0);
        }

        boolean fits(Cause cause) {
            return (this.entity.isEmpty() || cause.entity() != null && this.entity.stream().anyMatch(wanted -> wanted.tag()
                    ? cause.entity().builtInRegistryHolder().is(TagKey.create(Registries.ENTITY_TYPE, wanted.id()))
                    : BuiltInRegistries.ENTITY_TYPE.getKey(cause.entity()).equals(wanted.id())))
                && (this.block.isEmpty() || cause.block() != null && this.block.stream().anyMatch(wanted -> wanted.tag()
                    ? cause.block().defaultBlockState().is(TagKey.create(Registries.BLOCK, wanted.id()))
                    : BuiltInRegistries.BLOCK.getKey(cause.block()).equals(wanted.id())))
                && (this.damage.isEmpty() || cause.damage() != null && this.damage.contains(cause.damage()))
                && (this.charged.isEmpty() || this.charged.get() == cause.charged())
                && (this.fire.isEmpty() || this.fire.get() == cause.fire());
        }
    }

    /**
     * The fireball.
     *
     * @param amount  how many billows
     * @param burn    how long they burn before they are smoke
     * @param sprites which sprites: {@code <sprites>_<0-3>_<0-7>} in {@code textures/particle}, from fresh to burnt out
     * @param glow    the colour it leaves on its own smoke for a moment
     */
    public record Fire(float amount, float burn, Identifier sprites, int glow) {
        static final Fire USUAL = new Fire(1.0F, 1.0F, ExplosionsReimagined.id("fire"), 0x4F3024);
        static final Codec<Fire> CODEC = RecordCodecBuilder.create(i -> i.group(
            share("amount").forGetter(Fire::amount),
            some("burn").forGetter(Fire::burn),
            Identifier.CODEC.optionalFieldOf("sprites", USUAL.sprites).forGetter(Fire::sprites),
            rgb("glow", USUAL.glow).forGetter(Fire::glow)
        ).apply(i, Fire::new));
    }

    /** The burning fragments. */
    public record Embers(float amount, float speed, Identifier sprite) {
        static final Embers USUAL = new Embers(1.0F, 1.0F, ExplosionsReimagined.id("ember"));
        static final Codec<Embers> CODEC = RecordCodecBuilder.create(i -> i.group(
            share("amount").forGetter(Embers::amount),
            share("speed").forGetter(Embers::speed),
            Identifier.CODEC.optionalFieldOf("sprite", USUAL.sprite).forGetter(Embers::sprite)
        ).apply(i, Embers::new));
    }

    /**
     * The smoke.
     *
     * @param ground how much of the ground's colour is in it, 0..1
     * @param column how much keeps rising from the crater
     * @param linger how long it stays
     */
    public record Smoke(int color, float ground, float column, float linger) {
        static final Smoke USUAL = new Smoke(0x3A3735, 0.22F, 1.0F, 1.0F);
        static final Codec<Smoke> CODEC = RecordCodecBuilder.create(i -> i.group(
            rgb("color", USUAL.color).forGetter(Smoke::color),
            Codec.floatRange(0.0F, 1.0F).optionalFieldOf("ground", USUAL.ground).forGetter(Smoke::ground),
            share("column").forGetter(Smoke::column),
            some("linger").forGetter(Smoke::linger)
        ).apply(i, Smoke::new));
    }

    /** The flash of light. */
    public record Flash(float size, int color) {
        static final Flash USUAL = new Flash(1.0F, 0xFFE09E);
        static final Codec<Flash> CODEC = RecordCodecBuilder.create(i -> i.group(
            share("size").forGetter(Flash::size),
            rgb("color", USUAL.color).forGetter(Flash::color)
        ).apply(i, Flash::new));
    }

    /** The shell of mist. */
    public record Wave(float strength, float reach, int color) {
        static final Wave USUAL = new Wave(1.0F, 1.0F, 0xF2F7FF);
        static final Codec<Wave> CODEC = RecordCodecBuilder.create(i -> i.group(
            share("strength").forGetter(Wave::strength),
            some("reach").forGetter(Wave::reach),
            rgb("color", USUAL.color).forGetter(Wave::color)
        ).apply(i, Wave::new));
    }

    /**
     * What it sounds like: how loud each part is, and the pitch of it all.
     *
     * @param accent one more sound over it, heard as far as the blast's body is
     */
    public record Sound(float crack, float body, float thump, float rumble, float pitch, Optional<Accent> accent) {
        static final Sound USUAL = new Sound(1.0F, 1.0F, 1.0F, 1.0F, 1.0F, Optional.empty());
        static final Codec<Sound> CODEC = RecordCodecBuilder.create(i -> i.group(
            share("crack").forGetter(Sound::crack),
            share("body").forGetter(Sound::body),
            share("thump").forGetter(Sound::thump),
            share("rumble").forGetter(Sound::rumble),
            some("pitch").forGetter(Sound::pitch),
            Accent.CODEC.optionalFieldOf("accent").forGetter(Sound::accent)
        ).apply(i, Sound::new));
    }

    /** A sound event by name. */
    public record Accent(Identifier sound, float volume, float pitch) {
        static final Codec<Accent> CODEC = RecordCodecBuilder.create(i -> i.group(
            Identifier.CODEC.fieldOf("sound").forGetter(Accent::sound),
            share("volume").forGetter(Accent::volume),
            some("pitch").forGetter(Accent::pitch)
        ).apply(i, Accent::new));
    }

    /**
     * What it does under water.
     *
     * @param bubbles how many bubbles it gives off, at once and after
     * @param plume   how much water it throws up through the surface
     * @param steam   how much steam it raises where its fire meets the water, and how loud it hisses: 0 for none
     * @param foam    the colour of the white water it churns up, before the water's own colour is mixed in
     */
    public record InWater(float bubbles, float plume, float steam, int foam) {
        static final InWater USUAL = new InWater(1.0F, 1.0F, 0.0F, 0xEAF4F7);
        static final Codec<InWater> CODEC = RecordCodecBuilder.create(i -> i.group(
            share("bubbles").forGetter(InWater::bubbles),
            share("plume").forGetter(InWater::plume),
            SHARE.optionalFieldOf("steam", USUAL.steam).forGetter(InWater::steam),
            rgb("foam", USUAL.foam).forGetter(InWater::foam)
        ).apply(i, InWater::new));
    }

    /** The ordinary blast, TNT's. */
    public static final BlastProfile USUAL = new BlastProfile(When.ALWAYS, Fire.USUAL, Embers.USUAL, Smoke.USUAL, 1.0F, Flash.USUAL, Wave.USUAL, Sound.USUAL, 1.0F,
        InWater.USUAL);

    public static final Codec<BlastProfile> CODEC = RecordCodecBuilder.create(i -> i.group(
        When.CODEC.optionalFieldOf("when", When.ALWAYS).forGetter(BlastProfile::when),
        Fire.CODEC.optionalFieldOf("fire", Fire.USUAL).forGetter(BlastProfile::fire),
        Embers.CODEC.optionalFieldOf("embers", Embers.USUAL).forGetter(BlastProfile::embers),
        Smoke.CODEC.optionalFieldOf("smoke", Smoke.USUAL).forGetter(BlastProfile::smoke),
        share("dust").forGetter(BlastProfile::dust),
        Flash.CODEC.optionalFieldOf("flash", Flash.USUAL).forGetter(BlastProfile::flash),
        Wave.CODEC.optionalFieldOf("shockwave", Wave.USUAL).forGetter(BlastProfile::shockwave),
        Sound.CODEC.optionalFieldOf("sound", Sound.USUAL).forGetter(BlastProfile::sound),
        share("shake").forGetter(BlastProfile::shake),
        InWater.CODEC.optionalFieldOf("water", InWater.USUAL).forGetter(BlastProfile::water)
    ).apply(i, BlastProfile::new));
}
