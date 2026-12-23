package net.bbsmc.cninit;

import com.google.common.collect.ImmutableList;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import net.bbsmc.cninit.client.Config;
import net.bbsmc.cninit.client.LocalizationNoticeScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackRepository;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.api.distmarker.Dist;
import org.slf4j.Logger;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

@Mod(value = BbsmcCnInit.MODID, dist = Dist.CLIENT)
public class BbsmcCnInit {
    public static final String MODID = "bbsmc_cn_init";
    public static final Logger LOGGER = LogUtils.getLogger();
    public static final Gson GSON = new Gson();
    public static final Gson GSON_PRETTY = new GsonBuilder().setPrettyPrinting().create();

    private static boolean configLoaded = false;
    private static boolean userAgreement = false;
    private static List<String> languagePacks = new ArrayList<>();
    private static JsonObject modpackJson = null;
    private static File configFile = null;

    public BbsmcCnInit(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.CLIENT, Config.SPEC);
        modEventBus.addListener(this::onClientSetup);

        NeoForge.EVENT_BUS.register(new ClientEventHandler());
    }

    private void onClientSetup(net.neoforged.fml.event.lifecycle.FMLClientSetupEvent event) {
        // No-op after ad removal
    }

    public static void writeJsonToFile(File file, JsonObject json) throws Exception {
        try (OutputStreamWriter writer = new OutputStreamWriter(Files.newOutputStream(file.toPath()), StandardCharsets.UTF_8)) {
            GSON_PRETTY.toJson(json, writer);
        }
    }

    public static void markAgreed() {
        userAgreement = true;
    }

    /**
     * @return 是否实际执行了重排并触发了资源重载（false = 已就位，跳过）
     */
    public static boolean setupLanguageAndPacks(Minecraft mc, List<String> packs) {
        if (packs.isEmpty()) return false;

        File resourcePacksDir = new File(mc.gameDirectory, "resourcepacks");
        PackRepository packRepository = mc.getResourcePackRepository();

        List<String> packsToEnable = new ArrayList<>();
        for (String packName : packs) {
            File packFile = new File(resourcePacksDir, packName);
            String packId = "file/" + packName;
            if (packFile.exists() && packRepository.getPack(packId) != null) {
                packsToEnable.add(packId);
            } else {
                LOGGER.warn("Resource pack not found: {}", packName);
            }
        }
        if (packsToEnable.isEmpty()) return false;

        // 用 getSelectedPacks() 拿到有序 ImmutableList（不能用 getSelectedIds()，那是 ImmutableSet）
        List<String> selected = new ArrayList<>();
        for (Pack p : packRepository.getSelectedPacks()) {
            selected.add(p.getId());
        }

        // 顺序由 PackRepositoryMixin 在加载前排好，这里只管汉化包没启用的情况。
        // 只是顺序不对时不重载：大整合包重载一遍要多占几 GB 内存，会卡死在标题界面
        if (selected.containsAll(packsToEnable)) {
            LOGGER.debug("Resource packs already enabled, skipping reload");
            return false;
        }

        for (String packId : packsToEnable) {
            selected.remove(packId);
        }
        selected.addAll(packsToEnable);

        packRepository.setSelected(selected);
        mc.reloadResourcePacks();
        LOGGER.info("Enabled resource packs: {}", packsToEnable);
        return true;
    }

    /**
     * 把汉化包挪到列表末尾（末尾 = 最高优先级，FallbackResourceManager 从末尾向前查找资源）。
     * 用户点过"继续"、或者列表里没有汉化包时原样返回。
     */
    public static List<Pack> promoteLanguagePacks(List<Pack> selected) {
        loadConfig();
        if (userAgreement || languagePacks.isEmpty()) return selected;

        List<Pack> promoted = new ArrayList<>();
        for (String packName : languagePacks) {
            for (Pack p : selected) {
                if (p.getId().equals("file/" + packName)) promoted.add(p);
            }
        }
        if (promoted.isEmpty()) return selected;

        List<Pack> result = new ArrayList<>(selected);
        result.removeAll(promoted);
        result.addAll(promoted);
        return ImmutableList.copyOf(result);
    }

    private static synchronized void loadConfig() {
        if (configLoaded) {
            return;
        }
        configLoaded = true;

        configFile = new File(FMLPaths.GAMEDIR.get().toFile(), "config/modpack_info.json");
        if (!configFile.exists()) {
            LOGGER.debug("modpack_info.json not found, skipping auto setup");
            userAgreement = true;
            return;
        }

        try (InputStreamReader reader = new InputStreamReader(new FileInputStream(configFile), StandardCharsets.UTF_8)) {
            modpackJson = GSON.fromJson(reader, JsonObject.class);

            if (modpackJson.has("user_agreement")) {
                userAgreement = modpackJson.get("user_agreement").getAsBoolean();
            }

            JsonArray packsArray = modpackJson.getAsJsonArray("language_packs");
            if (packsArray != null) {
                for (int i = 0; i < packsArray.size(); i++) {
                    languagePacks.add(packsArray.get(i).getAsString());
                }
            }
        } catch (Exception e) {
            LOGGER.error("Failed to read modpack_info.json", e);
            userAgreement = true;
        }

    }

    public static class ClientEventHandler {
        private boolean setupDone = false;

        @SubscribeEvent
        public void onClientTick(ClientTickEvent.Post event) {
            if (setupDone) {
                return;
            }

            Minecraft mc = Minecraft.getInstance();
            if (mc.gui.screen() == null && mc.level == null) {
                return;
            }

            setupDone = true;
            loadConfig();
            // 只在用户尚未点击过"继续"时检查汉化包有没有启用，已经同意过的用户直接跳过
            if (!userAgreement) {
                setupLanguageAndPacks(mc, languagePacks);
            }
        }

        @SubscribeEvent
        public void onScreenOpening(ScreenEvent.Opening event) {
            if (userAgreement) {
                return;
            }

            if (!configLoaded) {
                loadConfig();
            }

            if (userAgreement) {
                return;
            }

            if (event.getNewScreen() instanceof SelectWorldScreen
                    || event.getNewScreen() instanceof JoinMultiplayerScreen) {
                event.setNewScreen(new LocalizationNoticeScreen(modpackJson, languagePacks, configFile));
            }
        }
    }
}
