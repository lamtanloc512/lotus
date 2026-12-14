Lotus Studio 0.1.7 for Windows (preview, not signed)

1. Install it with LotusStudio-0.1.7-windows-x64-setup.exe, which puts it in Program Files (or, for you alone, in
   %LOCALAPPDATA%\Programs) with a Start menu entry and an uninstaller. Or unzip the LotusStudio folder of the zip
   anywhere and run LotusStudio.exe from there.
2. Windows SmartScreen asks once because the program is not signed: More info > Run anyway.
3. Lotus Studio opens the folder open last time; Ctrl+O opens another. LotusStudio.exe <folder> opens that one,
   and --dark or --light picks the look.

The agent from a terminal: lotus-agent.cmd [-C folder] [--mode m] [--yes] [--json] request...
or lotus-agent.cmd acp for editors that speak the Agent Client Protocol.

Not yet on Windows: the terminal panel and task runner (ConPTY is planned).
Lotus Studio carries its own Java 25 runtime (OpenJDK, GPLv2 with the Classpath Exception): no Java to install.
Licence: Apache-2.0 (LICENSE, NOTICE).
