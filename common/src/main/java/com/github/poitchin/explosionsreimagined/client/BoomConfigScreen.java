package com.github.poitchin.explosionsreimagined.client;

import com.github.poitchin.explosionsreimagined.blast.BlastRules;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.ActiveTextCollector;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.HasGamemasterPermissionReaction;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundSetGameRulePacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.level.gamerules.GameRule;
import org.jspecify.annotations.Nullable;

/**
 * The settings in {@link BoomConfig}, and the world's {@link BlastRules}. Changes to the settings count at once; Done keeps
 * them, Cancel and Escape put back what was there. The rules are asked from the server and sent back on Done, as the game's
 * own game rules screen does it, so only players who may use commands can change them.
 */
public final class BoomConfigScreen extends OptionsSubScreen implements HasGamemasterPermissionReaction {
    private static final String KEY = "options.explosions_reimagined.";
    /** The world's rules, by the name their texts go by. */
    private static final Map<String, GameRule<Boolean>> RULES = new LinkedHashMap<>();
    private static boolean wanted;

    static {
        RULES.put("natural_craters", BlastRules.NATURAL_CRATERS);
        RULES.put("shatter_glass", BlastRules.SHATTER_GLASS);
        RULES.put("strip_leaves", BlastRules.STRIP_LEAVES);
        RULES.put("rubble", BlastRules.RUBBLE);
        RULES.put("hot_craters", BlastRules.HOT_CRATERS);
    }

    private final BoomConfig before = BoomConfig.get().copy();
    /** What does nothing while the effects are off. */
    private final List<AbstractWidget> effects = new ArrayList<>();
    /** The rules as the server had them, and as they are on this screen. Empty until the server has answered. */
    private final Map<GameRule<Boolean>, Boolean> rulesBefore = new LinkedHashMap<>();
    private final Map<GameRule<Boolean>, Boolean> rules = new LinkedHashMap<>();
    private boolean asked;
    private boolean answered;
    private boolean saved;

    public BoomConfigScreen(@Nullable Screen parent) {
        super(parent, Minecraft.getInstance().options, Component.translatable(KEY + "title"));
    }

    /** For the command: the chat it was typed in closes after it has run, and would take the screen with it. */
    public static void openSoon() {
        wanted = true;
    }

    static void cancelOpen() {
        wanted = false;
    }

    static void tick(Minecraft minecraft) {
        if (wanted && minecraft.gui.screen() == null) {
            wanted = false;
            minecraft.gui.setScreen(new BoomConfigScreen(null));
        }
    }

    @Override
    protected void init() {
        // Also comes by after Reset, and when the server's rules arrive: stay where the player was.
        double scrolled = this.list != null ? this.list.scrollAmount() : 0;
        this.layout.removeChildren();
        this.effects.clear();
        super.init();
        if (this.list != null) {
            this.list.setScrollAmount(scrolled);
        }
    }

    @Override
    protected void addOptions() {
        BoomConfig config = BoomConfig.get();
        this.list.addBig(toggle("enabled", 310, config.enabled, on -> {
            config.enabled = on;
            this.effects.forEach(widget -> widget.active = on);
        }));

        this.list.addHeader(heading("look"));
        this.addEffects(slider("smoke", config.smoke, share -> config.smoke = share), slider("debris", config.debris, share -> config.debris = share));
        this.addEffects(toggle("flash", 150, config.flash, on -> config.flash = on), toggle("shockwave", 150, config.shockwave, on -> config.shockwave = on));
        this.addEffects(toggle("mushroom_clouds", 150, config.mushroomClouds, on -> config.mushroomClouds = on),
            toggle("scorched_ground", 150, config.scorchedGround, on -> config.scorchedGround = on));

        this.list.addHeader(heading("feel"));
        this.addEffects(slider("camera_shake", config.cameraShake, share -> config.cameraShake = share),
            toggle("delayed_sound", 150, config.delayedSound, on -> config.delayedSound = on));

        this.list.addHeader(heading("world"));
        this.addRules();
        this.effects.forEach(widget -> widget.active = config.enabled);
    }

    private void addEffects(AbstractWidget left, @Nullable AbstractWidget right) {
        this.effects.add(left);
        if (right != null) {
            this.effects.add(right);
        }
        this.list.addSmall(left, right);
    }

    /** Craters, glass, leaves and rubble belong to the world, not to this player: switches for them, or why there are none. */
    private void addRules() {
        String state = this.rulesState();
        this.list.addBig(new Note(Component.translatable(KEY + "world." + state).withStyle(ChatFormatting.GRAY), this.font));
        List<AbstractWidget> switches = new ArrayList<>();
        RULES.forEach((name, rule) -> {
            Component label = Component.translatable(KEY + "rule." + name);
            Tooltip tooltip = Tooltip.create(Component.translatable(rule.getDescriptionId() + ".description"));
            Boolean now = this.rules.get(rule);
            if (now != null) {
                switches.add(CycleButton.onOffBuilder(now).withTooltip(on -> tooltip)
                    .create(0, 0, 150, 20, label, (button, on) -> this.rules.put(rule, on)));
            } else {
                // Without a value from the server, there is nothing true to show.
                Button button = Button.builder(label, b -> { }).width(150).tooltip(tooltip).build();
                button.active = false;
                switches.add(button);
            }
        });
        for (int i = 0; i < switches.size(); i += 2) {
            this.list.addSmall(switches.get(i), i + 1 < switches.size() ? switches.get(i + 1) : null);
        }
    }

    private String rulesState() {
        if (this.minecraft.player == null) {
            return "no_world";
        }
        IntegratedServer server = this.minecraft.getSingleplayerServer();
        if (server != null && server.isHardcore()) {
            return "hardcore";
        }
        // As on the game's own World Options screen.
        if (!this.minecraft.player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) {
            return "not_allowed";
        }
        if (!this.asked) {
            this.asked = true;
            this.minecraft.player.connection.send(new ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.REQUEST_GAMERULE_VALUES));
        }
        if (!this.answered) {
            return "asking";
        }
        return this.rules.isEmpty() ? "missing" : "everyone";
    }

    /** The server's answer to {@link ServerboundClientCommandPacket.Action#REQUEST_GAMERULE_VALUES}. */
    public void onGameRuleValues(Map<ResourceKey<GameRule<?>>, String> values) {
        if (this.answered || !this.asked) {
            return;
        }
        this.answered = true;
        for (GameRule<Boolean> rule : RULES.values()) {
            BuiltInRegistries.GAME_RULE.getResourceKey(rule).map(values::get).ifPresent(value -> rule.deserialize(value).result().ifPresent(on -> {
                this.rulesBefore.put(rule, on);
                this.rules.put(rule, on);
            }));
        }
        this.rebuildWidgets();
    }

    @Override
    public void onGamemasterPermissionChanged(boolean allowed) {
        // Lost: what we know may be out of date, and changes would be refused. Gained: ask.
        this.asked = false;
        this.answered = false;
        this.rulesBefore.clear();
        this.rules.clear();
        this.rebuildWidgets();
    }

    private void sendRules() {
        List<ServerboundSetGameRulePacket.Entry> changed = new ArrayList<>();
        this.rules.forEach((rule, on) -> {
            if (!on.equals(this.rulesBefore.get(rule))) {
                BuiltInRegistries.GAME_RULE.getResourceKey(rule).ifPresent(key -> changed.add(new ServerboundSetGameRulePacket.Entry(key, rule.serialize(on))));
            }
        });
        if (!changed.isEmpty() && this.minecraft.player != null) {
            this.minecraft.player.connection.send(new ServerboundSetGameRulePacket(changed));
        }
    }

    @Override
    protected void addFooter() {
        LinearLayout footer = this.layout.addToFooter(LinearLayout.horizontal().spacing(8));
        footer.addChild(Button.builder(Component.translatable("controls.reset"), button -> {
            BoomConfig.get().set(new BoomConfig());
            this.rules.replaceAll((rule, on) -> rule.defaultValue());
            this.rebuildWidgets();
        }).width(98).build());
        footer.addChild(Button.builder(CommonComponents.GUI_CANCEL, button -> this.onClose()).width(98).build());
        footer.addChild(Button.builder(CommonComponents.GUI_DONE, button -> {
            this.saved = true;
            BoomConfig.get().save();
            this.sendRules();
            this.minecraft.gui.setScreen(this.lastScreen);
        }).width(98).build());
    }

    @Override
    public void onClose() {
        this.minecraft.gui.setScreen(this.lastScreen);
    }

    @Override
    public void removed() {
        // The game's own options haven't changed; put back live edits if the screen closed without Done.
        if (!this.saved) {
            BoomConfig.get().set(this.before);
        }
    }

    private static CycleButton<Boolean> toggle(String name, int width, boolean now, Consumer<Boolean> change) {
        Tooltip tooltip = Tooltip.create(Component.translatable(KEY + name + ".tooltip"));
        return CycleButton.onOffBuilder(now).withTooltip(on -> tooltip).create(0, 0, width, 20, Component.translatable(KEY + name), (button, on) -> change.accept(on));
    }

    private static ShareSlider slider(String name, float now, Consumer<Float> change) {
        ShareSlider slider = new ShareSlider(Component.translatable(KEY + name), now, change);
        slider.setTooltip(Tooltip.create(Component.translatable(KEY + name + ".tooltip")));
        return slider;
    }

    /** Off to 200%, in steps of 5%. */
    private static final class ShareSlider extends AbstractSliderButton {
        private static final int STEPS = 40;
        private final Component name;
        private final Consumer<Float> change;

        ShareSlider(Component name, float now, Consumer<Float> change) {
            super(0, 0, 150, 20, Component.empty(), now / BoomConfig.MOST);
            this.name = name;
            this.change = change;
            this.updateMessage();
        }

        private int step() {
            return (int) Math.round(this.value * STEPS);
        }

        @Override
        protected void updateMessage() {
            int percent = Math.round(this.step() * 100 * BoomConfig.MOST / STEPS);
            this.setMessage(percent == 0 ? CommonComponents.optionStatus(this.name, false) : Component.translatable("options.percent_value", this.name, percent));
        }

        @Override
        protected void applyValue() {
            this.change.accept(this.step() * BoomConfig.MOST / STEPS);
        }
    }

    /** A line of text, centred like the section titles. */
    private static final class Note extends StringWidget {
        Note(Component text, net.minecraft.client.gui.Font font) {
            super(310, 12, text, font);
        }

        @Override
        public void visitLines(ActiveTextCollector output) {
            int x = this.getX() + (this.getWidth() - this.getFont().width(this.getMessage())) / 2;
            output.accept(x, this.getY() + (this.getHeight() - 9) / 2, this.getMessage().getVisualOrderText());
        }
    }

    /** Section titles as the game rules screen draws its own: bold, yellow and underlined. */
    private static Component heading(String key) {
        return Component.translatable(KEY + key).withStyle(ChatFormatting.BOLD, ChatFormatting.YELLOW, ChatFormatting.UNDERLINE);
    }

}
