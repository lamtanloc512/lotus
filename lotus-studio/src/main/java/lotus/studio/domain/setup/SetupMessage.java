package lotus.studio.domain.setup;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.McpStatus;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.scope.McpProbe;
import lotus.agent.setup.Import;
import lotus.agent.setup.Importer;
import lotus.agent.setup.Item;
import lotus.agent.setup.McpScope;
import lotus.agent.setup.Snapshot;
import lotus.agent.setup.Target;
import lotus.api.Result;
import lotus.studio.domain.Message;

/**
 * What happens on Settings › Skills &amp; MCP: the section opens and its store is read, a scope or
 * a filter is picked, a switch is turned for a target, the MCP dialog opens (adding a server,
 * editing one), each of its fields is typed, Return tries the server and writes it, a server is
 * asked about before it is removed, and each answer comes back. Value types.
 *
 * <p>The form's messages are here rather than in a family of their own: the dialog is part of this
 * page's state ({@link Setup#form}).
 */
public sealed interface SetupMessage extends Message {

  /** The section is shown: read the store, the project's layer for the open folder. */
  record Show() implements SetupMessage {}

  /** Show the project's switches, or every project's. */
  record ScopePicked(boolean project) implements SetupMessage {}

  /** The filter is now {@code text}. */
  record Filter(String text) implements SetupMessage {
    public Filter {
      Objects.requireNonNull(text, "text");
    }
  }

  /**
   * Switch {@code item} {@code on} for {@code target}, in the shown scope's layer; the store is
   * written and read again.
   */
  record Toggle(Item item, Target target, boolean on) implements SetupMessage {
    public Toggle {
      Objects.requireNonNull(item, "item");
      Objects.requireNonNull(target, "target");
    }
  }

  /** Let {@code item} inherit the global switches again in this project. */
  record Inherit(Item item) implements SetupMessage {
    public Inherit {
      Objects.requireNonNull(item, "item");
    }
  }

  /** Ask what an import of Claude Code's and Codex's setups would copy in. */
  record AskImport() implements SetupMessage {}

  /** What an import would copy in now, or why it could not be read. */
  record PlanImported(Result<Import.Plan> plan) implements SetupMessage {
    public PlanImported {
      Objects.requireNonNull(plan, "plan");
    }
  }

  /** Apply the import the page shows. */
  record ApplyImport() implements SetupMessage {}

  /** Close what an import would copy, applying nothing. */
  record CancelImport() implements SetupMessage {}

  /** What the import copied in, and what it could not. */
  record Imported(Result<Importer.Result> result) implements SetupMessage {
    public Imported {
      Objects.requireNonNull(result, "result");
    }
  }

  /** Read the store again. */
  record Reload() implements SetupMessage {}

  /** Open the dialog to add a server. */
  record Add() implements SetupMessage {}

  /** Open the dialog to edit the MCP server called {@code name}. */
  record Edit(String name) implements SetupMessage {
    public Edit {
      Objects.requireNonNull(name, "name");
    }
  }

  /** Close the dialog, writing nothing. */
  record Cancel() implements SetupMessage {}

  /** The Paste field is now {@code text}. */
  record Paste(String text) implements SetupMessage {
    public Paste {
      Objects.requireNonNull(text, "text");
    }
  }

  /** The server's name is now {@code text}. */
  record Name(String text) implements SetupMessage {
    public Name {
      Objects.requireNonNull(text, "text");
    }
  }

  /** The server runs as a command ({@code LOCAL}) or is reached at an address ({@code REMOTE}). */
  record Transport(McpDraft.Transport transport) implements SetupMessage {
    public Transport {
      Objects.requireNonNull(transport, "transport");
    }
  }

  /** The command is now {@code text}. */
  record Command(String text) implements SetupMessage {
    public Command {
      Objects.requireNonNull(text, "text");
    }
  }

  /** The arguments are now {@code text}. */
  record Args(String text) implements SetupMessage {
    public Args {
      Objects.requireNonNull(text, "text");
    }
  }

  /** The address is now {@code text}. */
  record Address(String text) implements SetupMessage {
    public Address {
      Objects.requireNonNull(text, "text");
    }
  }

  /** Row {@code row}'s variable name is now {@code text}. */
  record VariableKey(int row, String text) implements SetupMessage {
    public VariableKey {
      Objects.requireNonNull(text, "text");
    }
  }

  /** Row {@code row}'s value is now {@code text}. */
  record VariableValue(int row, String text) implements SetupMessage {
    public VariableValue {
      Objects.requireNonNull(text, "text");
    }
  }

  /** Keep row {@code row}'s value in the secret store ({@code store}) or in the file. */
  record KeepInStore(int row, boolean store) implements SetupMessage {}

  /** Show row {@code row}'s value in clear, or masked. */
  record ShowValue(int row, boolean shown) implements SetupMessage {}

  /** Keep the secrets in the arguments or the address in the store, or in the file. */
  record KeepInline(boolean store) implements SetupMessage {}

  /** Show the arguments or the address in clear, or masked, while they hold a secret. */
  record ShowInline(boolean shown) implements SetupMessage {}

  /** Add a variable to the dialog. */
  record AddVariable() implements SetupMessage {}

  /** Remove row {@code row} from the dialog. */
  record RemoveVariable(int row) implements SetupMessage {}

  /** Write the server for {@code scope}. */
  record WriteScope(McpScope scope) implements SetupMessage {
    public WriteScope {
      Objects.requireNonNull(scope, "scope");
    }
  }

  /** Check the fields, connect as the agent would, then write the server. */
  record Save() implements SetupMessage {}

  /** Write the server without a connection that answered. */
  record SaveAnyway() implements SetupMessage {}

  /** Ask before the MCP server called {@code name} is removed. */
  record AskRemove(String name) implements SetupMessage {
    public AskRemove {
      Objects.requireNonNull(name, "name");
    }
  }

  /** The answer to "Remove this server?": {@code remove} or not. */
  record Remove(boolean remove) implements SetupMessage {}

  /**
   * The store as it was read for {@code root}, or why it could not be. {@code root} is empty when
   * no folder is open, and names a folder no longer open when the page moved on; such an answer
   * changes nothing.
   */
  record Read(Optional<Path> root, Result<Snapshot> snapshot) implements SetupMessage {
    public Read {
      Objects.requireNonNull(root, "root");
      Objects.requireNonNull(snapshot, "snapshot");
    }
  }

  /**
   * The store as it is after a write, or why the write failed; {@code root} as for {@link Read}.
   */
  record Written(Optional<Path> root, Result<Snapshot> snapshot) implements SetupMessage {
    public Written {
      Objects.requireNonNull(root, "root");
      Objects.requireNonNull(snapshot, "snapshot");
    }
  }

  /** Ask a short-lived Claude Code in the open folder how its MCP servers stand. */
  record CheckSignIns() implements SetupMessage {}

  /**
   * How Claude Code's MCP servers stand in the open folder: empty when it said nothing about it, or
   * why it could not be asked.
   */
  record SignInsChecked(Result<Optional<List<McpStatus>>> servers) implements SetupMessage {
    public SignInsChecked {
      Objects.requireNonNull(servers, "servers");
    }
  }

  /**
   * Ask Claude Code to sign in to {@code server}, as {@code reach} says who it reaches, and open
   * the page it gives in the browser.
   */
  record SignIn(String server, ClaudeCode.Reach reach) implements SetupMessage {
    public SignIn {
      Objects.requireNonNull(server, "server");
      Objects.requireNonNull(reach, "reach");
    }
  }

  /** The sign-in to {@code server} ended: how it stands, or why it failed. */
  record SignedIn(String server, Result<Optional<McpStatus>> status) implements SetupMessage {
    public SignedIn {
      Objects.requireNonNull(server, "server");
      Objects.requireNonNull(status, "status");
    }
  }

  /** Stop the sign-in to {@code server} that runs: Claude Code stops waiting for the browser. */
  record CancelSignIn(String server) implements SetupMessage {
    public CancelSignIn {
      Objects.requireNonNull(server, "server");
    }
  }

  /**
   * Sign in to {@code server} with Claude Code's own {@code claude mcp login}, in a terminal tab in
   * the open folder.
   */
  record LoginInTerminal(String server) implements SetupMessage {
    public LoginInTerminal {
      Objects.requireNonNull(server, "server");
    }
  }

  /** The shell line that signs in to {@code server} in a terminal, or why there is none. */
  record LoginLine(String server, Result<String> line) implements SetupMessage {
    public LoginLine {
      Objects.requireNonNull(server, "server");
      Objects.requireNonNull(line, "line");
    }
  }

  /** Where secrets are kept, for the dialog. */
  record Where(String where) implements SetupMessage {
    public Where {
      Objects.requireNonNull(where, "where");
    }
  }

  /** The connection for attempt {@code attempt} said {@code outcome}. */
  record Probed(int attempt, McpProbe.Outcome outcome) implements SetupMessage {
    public Probed {
      Objects.requireNonNull(outcome, "outcome");
    }
  }

  /** The server {@code name} was written in {@code file}, or why not. */
  record Saved(String name, Result<Path> file) implements SetupMessage {
    public Saved {
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(file, "file");
    }
  }

  /** The server {@code name} was removed, or why not. */
  record Removed(String name, Result<Path> file) implements SetupMessage {
    public Removed {
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(file, "file");
    }
  }
}
