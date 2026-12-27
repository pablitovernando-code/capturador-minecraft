package es.roy.capturadorminecraft;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Adaptador de entrada para Minecraft 26.3. */
public final class CapturadorMinecraftCliente implements ClientModInitializer {
    public static final String MOD_ID = "capturador_minecraft";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final KeyMapping.Category CATEGORIA =
            KeyMapping.Category.register(
                    Identifier.fromNamespaceAndPath(MOD_ID, "general")
            );

    private static final KeyMapping TECLA_CAPTURA =
            KeyMappingHelper.registerKeyMapping(
                    new KeyMapping(
                            "key.capturador_minecraft.capturar",
                            InputConstants.Type.KEYBOARD,
                            InputConstants.KEY_F9,
                            CATEGORIA
                    )
            );

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(cliente -> {
            while (TECLA_CAPTURA.consumeClick()) {
                ServicioCapturas.solicitarCaptura(cliente);
            }
        });

        ClientLifecycleEvents.CLIENT_STOPPING.register(ServicioCapturas::cerrar);
        LOGGER.info("Capturador de Minecraft iniciado para 26.3.");
    }
}
