package lotus.studio.application.lsp;

import lotus.studio.application.Request;
import lotus.studio.domain.lsp.ServerInventory;

/** Look at what serves each language: the managed installs, the search path, the choices. */
public record ScanServers() implements Request<ServerInventory> {}
