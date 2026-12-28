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

/** Adaptador de entrada para Minecraft 26.4.1. */
public final class CapturadorMinecraftCliente implements ClientModInitializer {
    public static final String MOD_ID = "capturador_minecraft";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final boolean MOTOR_EXPERIMENTAL =
            Boolean.getBoolean("capturador.motorExperimental");
    private static final boolean BENCHMARK_FORMATOS =
            ComparadorFormatos.estaActivado();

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

    private static final KeyMapping TECLA_BENCHMARK = BENCHMARK_FORMATOS
            ? KeyMappingHelper.registerKeyMapping(
                    new KeyMapping(
                            "key.capturador_minecraft.benchmark_formatos",
                            InputConstants.Type.KEYBOARD,
                            InputConstants.KEY_F10,
                            CATEGORIA
                    )
            )
            : null;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(cliente -> {
            if (MOTOR_EXPERIMENTAL) {
                MotorCapturaExperimental.procesarCapturasPendientes(cliente);
            }

            while (TECLA_CAPTURA.consumeClick()) {
                if (MOTOR_EXPERIMENTAL) {
                    MotorCapturaExperimental.solicitarCaptura(cliente);
                } else {
                    ServicioCapturas.solicitarCaptura(cliente);
                }
            }

            if (BENCHMARK_FORMATOS && TECLA_BENCHMARK != null) {
                while (TECLA_BENCHMARK.consumeClick()) {
                    ComparadorFormatos.solicitar(cliente);
                }
            }
        });

        ClientLifecycleEvents.CLIENT_STOPPING.register(cliente -> {
            MotorCapturaExperimental.cerrar(cliente);
            ServicioCapturas.cerrar(cliente);
            ComparadorFormatos.cerrar();
        });

        LOGGER.info(
                "Capturador de Minecraft iniciado para 26.4.1. Motor experimental: {}; benchmark de formatos: {}.",
                MOTOR_EXPERIMENTAL ? "activado" : "desactivado",
                BENCHMARK_FORMATOS ? "activado (F10)" : "desactivado"
        );
    }
}
