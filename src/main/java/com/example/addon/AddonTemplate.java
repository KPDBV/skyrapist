package com.example.addon;

import com.example.addon.commands.ChestGuyCommand;
import com.example.addon.commands.CommandExample;
import com.example.addon.hud.HudExample;
import com.example.addon.modules.AutoSmelter;
import com.example.addon.modules.ChestGuy;
import com.example.addon.modules.ChestHighlighter;
import com.example.addon.modules.FormationFollow;
import com.example.addon.modules.ModuleExample;
import com.example.addon.modules.MapRenderer;
import com.example.addon.modules.StripeBuilder;
import com.mojang.logging.LogUtils;
import meteordevelopment.meteorclient.addons.GithubRepo;
import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.commands.Commands;
import meteordevelopment.meteorclient.systems.hud.Hud;
import meteordevelopment.meteorclient.systems.hud.HudGroup;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;
import org.slf4j.Logger;

public class AddonTemplate extends MeteorAddon {
    public static final Logger LOG = LogUtils.getLogger();
    public static final Category CATEGORY = new Category("Example");
    public static final Category BUILDER_CATEGORY = new Category("Builder");
    public static final HudGroup HUD_GROUP = new HudGroup("Example");

    @Override
    public void onInitialize() {
        LOG.info("Initializing Meteor Addon Template");

        // Modules
        Modules.get().add(new ModuleExample());
        Modules.get().add(new MapRenderer());
        Modules.get().add(new StripeBuilder());
        Modules.get().add(new FormationFollow());
        Modules.get().add(new AutoSmelter());
        Modules.get().add(new ChestGuy());
        Modules.get().add(new ChestHighlighter());
        // Commands
        Commands.add(new CommandExample());
        Commands.add(new ChestGuyCommand());

        // HUD
        Hud.get().register(HudExample.INFO);
    }

    @Override
    public void onRegisterCategories() {
        Modules.registerCategory(CATEGORY);
        Modules.registerCategory(BUILDER_CATEGORY);
    }

    @Override
    public String getPackage() {
        return "com.example.addon";
    }

    @Override
    public GithubRepo getRepo() {
        return new GithubRepo("MeteorDevelopment", "meteor-addon-template");
    }
}
