package lotus.studio.application.ai;

import lotus.agent.opencode.SignIn;
import lotus.studio.application.Request;

/**
 * Beginning to sign in to the OpenCode account through OpenCode's own server; answers the page to
 * finish it in. Value type.
 */
public record StartOpenCodeSignIn() implements Request<SignIn.Attempt> {}
