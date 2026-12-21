package ax.ax.client;

import ax.ax.AxRiver;
import ax.ax.client.axiom.AxiomServices;
import ax.ax.client.tool.RiverTool;
import net.fabricmc.api.ClientModInitializer;

public class AxRiverClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		try {
			AxiomServices.registry().register(new RiverTool());
			AxRiver.LOGGER.info("Registered the River Generator tool with Axiom");
		} catch (Throwable t) {
			// Axiom missing or its API changed: do not take the game down with us
			AxRiver.LOGGER.error("Could not register the River tool - is Axiom installed?", t);
		}
	}
}
