package ax.ax.client.axiom;

import com.moulberry.axiomclientapi.regions.BlockRegion;
import com.moulberry.axiomclientapi.service.RegionProvider;
import com.moulberry.axiomclientapi.service.ToolRegistryService;
import com.moulberry.axiomclientapi.service.ToolService;

import java.util.ServiceLoader;

/**
 * Looks up the services that the Axiom mod provides at runtime (see AxiomClientAPI). Everything is
 * resolved lazily so that a missing Axiom produces one clear error instead of a crash at startup.
 */
public final class AxiomServices {
	private AxiomServices() {}

	private static RegionProvider regions;
	private static ToolService tools;
	private static ToolRegistryService registry;

	private static <T> T load(Class<T> type) {
		return ServiceLoader.load(type).findFirst()
			.orElseThrow(() -> new IllegalStateException("Missing " + type.getSimpleName() + " - is Axiom installed and loaded?"));
	}

	public static synchronized RegionProvider regions() {
		if (regions == null) regions = load(RegionProvider.class);
		return regions;
	}

	public static synchronized ToolService tools() {
		if (tools == null) tools = load(ToolService.class);
		return tools;
	}

	public static synchronized ToolRegistryService registry() {
		if (registry == null) registry = load(ToolRegistryService.class);
		return registry;
	}

	public static BlockRegion newBlockRegion() {
		return regions().createBlock();
	}
}
