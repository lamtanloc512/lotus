Lotuspad 0.1.1 for Windows (preview, not signed)

1. Unzip the Lotuspad folder anywhere, for example to %LOCALAPPDATA%\Programs\Lotuspad.
2. Run Lotuspad.exe. Windows SmartScreen asks once because the program is not signed:
   More info > Run anyway.
3. Lotuspad opens the folder open last time (your home folder the first time); Ctrl+O opens another.
   It follows Windows' light or dark app mode; Lotuspad.exe --dark or --light overrides it.

The agent from a terminal: lotus-agent.exe [-C folder] [--mode m] [--yes] [--json] request...
or lotus-agent.exe acp for editors that speak the Agent Client Protocol.

Not yet on Windows: the terminal panel and task runner (ConPTY is planned).
Lotuspad carries its own Java 25 runtime (OpenJDK, GPLv2 with the Classpath Exception): no Java to install.
Licence: Apache-2.0 (LICENSE, NOTICE).
