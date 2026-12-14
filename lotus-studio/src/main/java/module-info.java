/**
 * Lotus Studio: Lotuspad rebuilt in layers (ADR 0110). Domain, application, infrastructure, UI and
 * boot are packages under {@code lotus.studio}; inner layers never name outer ones. The CDI
 * container (ArC) makes the beans; only {@code boot} names it.
 */
@SuppressWarnings({"requires-automatic", "requires-transitive-automatic"})
open module lotus.studio {
  requires lotus.kit;
  requires lotus.desktop;
  requires lotus.render;
  requires lotus.process;
  requires lotus.git;
  requires lotus.syntax;
  requires lotus.core;
  requires lotus.agent;
  requires org.eclipse.lsp4j;
  requires org.eclipse.lsp4j.jsonrpc;
  requires com.google.gson;
  requires java.net.http;
  // the tests listen to lsp4j's java.util.logging; compile time only, for the language server's
  // module view of them
  requires static java.logging;
  // the bench reads a thread's allocated bytes; compile time only
  requires static jdk.management;
  requires jakarta.inject;
  requires jakarta.cdi;
  requires io.quarkus.arc;
  requires transitive io.quarkus.core;
  requires io.smallrye.config;

  exports lotus.studio.boot;
}
