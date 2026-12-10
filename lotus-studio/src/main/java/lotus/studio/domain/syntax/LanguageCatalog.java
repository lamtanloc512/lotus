package lotus.studio.domain.syntax;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The languages Lotus Studio knows beyond the few it has lexers of its own for: each a name, a
 * lexer and a set of keywords, found by a file's extension, by its whole name ({@code Dockerfile},
 * {@code .gitignore}) or by a code fence's word. Most are read by one lexer driven by how their
 * family writes comments and strings ({@link Lex}). Pure data, made once.
 */
final class LanguageCatalog {

  private LanguageCatalog() {}

  /**
   * How a family of languages writes comments and strings: its line comment tokens (a word such as
   * {@code REM} counts only at a line's start), a block comment's pair ({@code ""} for none), the
   * quotes of its strings, whether its keywords ignore case, and whether {@code \word} is a command
   * (TeX).
   */
  record Lex(
      List<String> lines,
      String open,
      String close,
      String quotes,
      boolean noCase,
      boolean commands) {
    Lex {
      lines = List.copyOf(lines);
    }

    static Lex of(String lines, String open, String close, String quotes) {
      return new Lex(
          lines.isEmpty() ? List.of() : List.of(lines.split(" ")),
          open,
          close,
          quotes,
          false,
          false);
    }

    Lex ignoringCase() {
      return new Lex(lines, open, close, quotes, true, commands);
    }

    Lex withCommands() {
      return new Lex(lines, open, close, quotes, noCase, true);
    }
  }

  /** The families the generic lexer reads, by the lexer name a {@link Languages.Language} gives. */
  static final Map<String, Lex> FAMILIES =
      Map.ofEntries(
          Map.entry("hashes", Lex.of("#", "", "", "\"'")),
          Map.entry("ignore", Lex.of("#", "", "", "")),
          Map.entry("ruby", Lex.of("#", "=begin", "=end", "\"'`")),
          Map.entry("julia", Lex.of("#", "#=", "=#", "\"'")),
          Map.entry("powershell", Lex.of("#", "<#", "#>", "\"'").ignoringCase()),
          Map.entry("coffee", Lex.of("#", "###", "###", "\"'`")),
          Map.entry("nix", Lex.of("#", "/*", "*/", "\"'")),
          Map.entry("hcl", Lex.of("# //", "/*", "*/", "\"")),
          Map.entry("php", Lex.of("// #", "/*", "*/", "\"'`")),
          Map.entry("dot", Lex.of("// #", "/*", "*/", "\"")),
          Map.entry("sql", Lex.of("--", "/*", "*/", "\"'`").ignoringCase()),
          Map.entry("lua", Lex.of("--", "--[[", "]]", "\"'")),
          Map.entry("haskell", Lex.of("--", "{-", "-}", "\"")),
          Map.entry("dashes", Lex.of("--", "", "", "\"")),
          Map.entry("vhdl", Lex.of("--", "", "", "\"").ignoringCase()),
          Map.entry("lisp", Lex.of(";", "#|", "|#", "\"")),
          Map.entry("asm", Lex.of("; #", "/*", "*/", "\"'")),
          Map.entry("percent", Lex.of("%", "", "", "\"")),
          Map.entry("tex", Lex.of("%", "", "", "").withCommands()),
          Map.entry("fortran", Lex.of("!", "", "", "\"'").ignoringCase()),
          Map.entry("basic", Lex.of("' REM", "", "", "\"").ignoringCase()),
          Map.entry("batch", Lex.of("REM ::", "", "", "\"").ignoringCase()),
          Map.entry("ml", Lex.of("", "(*", "*)", "\"")),
          Map.entry("fsharp", Lex.of("//", "(*", "*)", "\"")),
          Map.entry("pascal", Lex.of("//", "{", "}", "'").ignoringCase()),
          Map.entry("vim", Lex.of("\"", "", "", "'")),
          Map.entry("mermaid", Lex.of("%%", "", "", "\"")),
          Map.entry("plantuml", Lex.of("'", "/'", "'/", "\"")));

  private static Set<String> words(String all) {
    return Set.of(all.split(" "));
  }

  /**
   * The keywords of each language that has its own, by the key a {@link Languages.Language} names.
   */
  static final Map<String, Set<String>> KEYWORDS =
      Map.ofEntries(
          Map.entry(
              "cs",
              words(
                  "abstract as base bool break byte case catch char checked class const continue"
                      + " decimal default delegate do double else enum event explicit extern"
                      + " finally fixed float for foreach goto if implicit in int interface"
                      + " internal is lock long namespace new object operator out override params"
                      + " private protected public readonly record ref return sbyte sealed short"
                      + " sizeof stackalloc static string struct switch this throw try typeof uint"
                      + " ulong unchecked unsafe ushort using var virtual void volatile while async"
                      + " await get set init yield where when with")),
          Map.entry(
              "php",
              words(
                  "abstract and array as break callable case catch class clone const continue"
                      + " declare default do echo else elseif empty enddeclare endfor endforeach"
                      + " endif endswitch endwhile enum extends final finally fn for foreach"
                      + " function global goto if implements include include_once instanceof"
                      + " insteadof interface isset list match namespace new or print private"
                      + " protected public readonly require require_once return static switch throw"
                      + " trait try unset use var while xor yield")),
          Map.entry(
              "dart",
              words(
                  "abstract as assert async await break case catch class const continue covariant"
                      + " default deferred do dynamic else enum export extends extension external"
                      + " factory final finally for get if implements import in interface is late"
                      + " library mixin new on operator part required rethrow return sealed set"
                      + " show static super switch sync this throw try typedef var void when while"
                      + " with yield")),
          Map.entry(
              "zig",
              words(
                  "addrspace align allowzero and anyframe anytype asm async await break callconv"
                      + " catch comptime const continue defer else enum errdefer error export"
                      + " extern fn for if inline noalias nosuspend noinline opaque or orelse"
                      + " packed pub resume return linksection struct suspend switch test"
                      + " threadlocal try union unreachable usingnamespace var volatile while")),
          Map.entry(
              "groovy",
              words(
                  "abstract as assert boolean break byte case catch char class const continue def"
                      + " default do double else enum extends final finally float for goto if"
                      + " implements import in instanceof int interface long native new package"
                      + " private protected public return short static super switch synchronized"
                      + " this throw throws trait transient try var void volatile while")),
          Map.entry(
              "objc",
              words(
                  "auto break case char const continue default do double else enum extern float for"
                      + " goto if inline int long register return short signed sizeof static struct"
                      + " switch typedef union unsigned void volatile while id self super nil YES"
                      + " NO BOOL instancetype @interface @implementation @end @property @protocol"
                      + " @class @selector @synthesize")),
          Map.entry(
              "proto",
              words(
                  "syntax package import option message enum service rpc returns repeated optional"
                      + " required oneof map reserved extend extensions to max stream public weak"
                      + " double float int32 int64 uint32 uint64 sint32 sint64 fixed32 fixed64"
                      + " sfixed32 sfixed64 bool string bytes")),
          Map.entry(
              "solidity",
              words(
                  "pragma solidity import contract interface library is function modifier event"
                      + " struct enum mapping public private internal external pure view payable"
                      + " constant immutable override virtual returns return if else for while do"
                      + " break continue emit require revert assert new delete memory storage"
                      + " calldata address bool string bytes uint int using constructor fallback"
                      + " receive try catch")),
          Map.entry(
              "glsl",
              words(
                  "attribute const uniform varying buffer shared layout centroid flat smooth in out"
                      + " inout float double int void bool true false break continue do for while"
                      + " switch case default if else return discard struct precision highp mediump"
                      + " lowp vec2 vec3 vec4 mat2 mat3 mat4 sampler2D samplerCube fn let var")),
          Map.entry(
              "d",
              words(
                  "abstract alias align asm assert auto body bool break byte case cast catch char"
                      + " class const continue dchar debug default delegate deprecated do double"
                      + " else enum export extern final finally float for foreach function goto if"
                      + " immutable import in inout int interface is lazy long mixin module new"
                      + " nothrow out override package pragma private protected public pure real"
                      + " ref return scope shared short static struct super switch synchronized"
                      + " template this throw try typeof ubyte uint ulong union unittest ushort"
                      + " version void wchar while with")),
          Map.entry(
              "haxe",
              words(
                  "abstract break case cast catch class continue default do dynamic else enum"
                      + " extends extern final for function if implements import in inline"
                      + " interface macro new null override package private public return static"
                      + " super switch this throw try typedef untyped using var while")),
          Map.entry(
              "verilog",
              words(
                  "module endmodule input output inout wire reg logic always always_ff always_comb"
                      + " initial begin end if else case endcase for while assign parameter"
                      + " localparam posedge negedge generate endgenerate function endfunction task"
                      + " endtask integer")),
          Map.entry(
              "ocaml",
              words(
                  "and as assert begin class constraint do done downto else end exception external"
                      + " for fun function functor if in include inherit initializer lazy let match"
                      + " method module mutable new object of open or private rec sig struct then"
                      + " to try type val virtual when while with")),
          Map.entry(
              "fsharp",
              words(
                  "abstract and as assert base begin class default delegate do done downcast downto"
                      + " elif else end exception extern for fun function global if in inherit"
                      + " inline interface internal lazy let match member module mutable namespace"
                      + " new of open or override private public rec return static struct then to"
                      + " try type upcast use val void when while with yield")),
          Map.entry(
              "pascal",
              words(
                  "and array as begin case class const constructor destructor div do downto else"
                      + " end except exports file finally for function goto if implementation in"
                      + " inherited interface is label mod nil not object of or procedure program"
                      + " property raise record repeat set shl shr string then to try type unit"
                      + " until uses var while with xor")),
          Map.entry(
              "hcl",
              words(
                  "resource data variable output locals module provider terraform for_each count "
                      + "depends_on lifecycle dynamic for in if")),
          Map.entry("nix", words("let in with rec inherit import if then else assert or")),
          Map.entry(
              "graphql",
              words(
                  "query mutation subscription fragment on type interface union enum input scalar "
                      + "schema extend implements directive repeatable")),
          Map.entry("prisma", words("model enum datasource generator type view")),
          Map.entry(
              "ruby",
              words(
                  "BEGIN END alias and begin break case class def defined? do else elsif end ensure"
                      + " for if in module next not or redo rescue retry return self super then"
                      + " undef unless until when while yield require require_relative attr_reader"
                      + " attr_writer attr_accessor private protected public raise lambda proc"
                      + " puts")),
          Map.entry(
              "perl",
              words(
                  "my our local sub if elsif else unless while until for foreach do last next redo"
                      + " return use require package no and or not eq ne lt gt le ge cmp print say"
                      + " die warn")),
          Map.entry(
              "r",
              words(
                  "if else repeat while function for in next break library require return switch"
                      + " TRUE FALSE NULL NA Inf NaN")),
          Map.entry(
              "julia",
              words(
                  "baremodule begin break catch const continue do else elseif end export finally"
                      + " for function global if import let local macro module quote return struct"
                      + " try using while where mutable abstract primitive type")),
          Map.entry(
              "elixir",
              words(
                  "after and catch cond def defp defmodule defmacro defstruct defprotocol defimpl"
                      + " do else end fn for if import in not or quote raise receive require rescue"
                      + " try unless unquote use when with alias nil true false")),
          Map.entry(
              "erlang",
              words(
                  "after and andalso band begin bnot bor bsl bsr bxor case catch cond div end fun"
                      + " if let not of or orelse receive rem try when xor module export import"
                      + " record define")),
          Map.entry(
              "nim",
              words(
                  "addr and as asm bind block break case cast concept const continue converter"
                      + " defer discard distinct div do elif else end enum except export finally"
                      + " for from func if import in include interface is isnot iterator let macro"
                      + " method mixin mod nil not notin object of or out proc ptr raise ref return"
                      + " shl shr static template try tuple type using var when while xor yield")),
          Map.entry(
              "crystal",
              words(
                  "abstract alias annotation as begin break case class def do else elsif end ensure"
                      + " enum extend for fun if in include lib macro module next of out private"
                      + " protected require rescue return select self struct super then type typeof"
                      + " union unless until when while with yield")),
          Map.entry(
              "tcl",
              words(
                  "proc set if else elseif for foreach while switch return break continue expr puts"
                      + " global upvar namespace package source")),
          Map.entry(
              "powershell",
              words(
                  "begin break catch class continue data define do dynamicparam else elseif end"
                      + " enum exit filter finally for foreach from function hidden if in param"
                      + " process return static switch throw trap try until using var while")),
          Map.entry(
              "batch",
              words(
                  "echo set if else goto call exit for in do not exist defined errorlevel "
                      + "setlocal endlocal shift pause cd pushd popd")),
          Map.entry(
              "awk",
              words(
                  "BEGIN END if else while for do break continue next exit return function print "
                      + "printf getline delete in")),
          Map.entry(
              "make",
              words(
                  "ifeq ifneq ifdef ifndef else endif include define endef export override "
                      + ".PHONY")),
          Map.entry(
              "docker",
              words(
                  "FROM AS RUN CMD LABEL EXPOSE ENV ADD COPY ENTRYPOINT VOLUME USER WORKDIR ARG "
                      + "ONBUILD STOPSIGNAL HEALTHCHECK SHELL MAINTAINER")),
          Map.entry(
              "cmake",
              words(
                  "add_executable add_library add_subdirectory cmake_minimum_required project set"
                      + " if else elseif endif foreach endforeach function endfunction macro"
                      + " endmacro find_package include install message option"
                      + " target_link_libraries target_include_directories"
                      + " target_compile_options")),
          Map.entry(
              "gdscript",
              words(
                  "if elif else for while match break continue pass return class class_name extends"
                      + " is in as self signal func static const enum var onready export setget"
                      + " await")),
          Map.entry(
              "sql",
              words(
                  "select from where insert into values update set delete create table view index"
                      + " drop alter add column primary key foreign references join inner left"
                      + " right outer full on group by order having limit offset union all distinct"
                      + " as and or not null is in between like exists case when then else end"
                      + " begin commit rollback transaction with returning default unique check"
                      + " constraint database schema grant revoke if replace")),
          Map.entry(
              "lua",
              words(
                  "and break do else elseif end false for function goto if in local nil not or "
                      + "repeat return then true until while")),
          Map.entry(
              "haskell",
              words(
                  "case class data default deriving do else foreign if import in infix infixl"
                      + " infixr instance let module newtype of then type where qualified as hiding"
                      + " forall")),
          Map.entry(
              "elm",
              words("if then else case of let in type alias module exposing import as port")),
          Map.entry(
              "ada",
              words(
                  "abort abs abstract accept access aliased all and array at begin body case"
                      + " constant declare delay delta digits do else elsif end entry exception"
                      + " exit for function generic goto if in interface is limited loop mod new"
                      + " not null of or others out overriding package pragma private procedure"
                      + " protected raise range record rem renames requeue return reverse select"
                      + " separate subtype synchronized tagged task terminate then type until use"
                      + " when while with xor")),
          Map.entry(
              "vhdl",
              words(
                  "architecture begin end entity is of port in out signal process if then else"
                      + " elsif case when others loop for generate component map library use all"
                      + " variable constant type downto to")),
          Map.entry(
              "clojure",
              words(
                  "def defn defn- defmacro defrecord defprotocol let fn if do when cond loop "
                      + "recur ns require import try catch finally throw case and or not")),
          Map.entry(
              "lisp",
              words(
                  "defun defmacro defvar defparameter defconstant let let* lambda if cond when"
                      + " unless progn setq setf loop do dolist dotimes define define-syntax begin"
                      + " and or quote require provide")),
          Map.entry(
              "fortran",
              words(
                  "program end module use implicit none integer real double precision complex"
                      + " logical character parameter dimension allocatable intent in out inout"
                      + " subroutine function call return if then else do while select case"
                      + " contains type")),
          Map.entry(
              "basic",
              words(
                  "dim as if then else elseif end sub function return for each next while wend do"
                      + " loop select case public private class module new set let const call exit"
                      + " byval byref true false nothing and or not")),
          Map.entry(
              "coffee",
              words(
                  "if then else unless for in of while until loop break continue return try catch"
                      + " finally throw class extends new do when and or not is isnt yes no on"
                      + " off")),
          Map.entry(
              "vim",
              words(
                  "if else elseif endif for endfor while endwhile function endfunction let call"
                      + " return set map nnoremap inoremap vnoremap autocmd augroup command")),
          Map.entry(
              "thrift",
              words(
                  "namespace include struct union exception enum service typedef const required"
                      + " optional throws oneway void bool byte i16 i32 i64 double string binary"
                      + " map list set")),
          Map.entry("dot", words("graph digraph subgraph node edge strict")),
          Map.entry(
              "plantuml",
              words(
                  "@startuml @enduml participant actor class interface package note end as "
                      + "if else endif while endwhile start stop")),
          Map.entry(
              "mermaid",
              words(
                  "graph flowchart sequenceDiagram classDiagram stateDiagram gantt pie subgraph "
                      + "end participant actor note loop alt else opt par and")));

  private static final Map<String, Languages.Language> BY_EXTENSION = new HashMap<>();
  private static final Map<String, Languages.Language> BY_NAME = new HashMap<>();

  private static void ext(String name, String lexer, String keywords, String extensions) {
    var language = new Languages.Language(name, lexer, keywords);
    for (var e : extensions.split(" ")) {
      BY_EXTENSION.put(e, language);
    }
  }

  private static void named(String name, String lexer, String keywords, String names) {
    var language = new Languages.Language(name, lexer, keywords);
    for (var n : names.split(" ")) {
      BY_NAME.put(n, language);
    }
  }

  static {
    ext("C#", "c", "cs", "cs csx cake");
    ext("PHP", "php", "php", "php phtml php3 php4 php5 phps");
    ext("Dart", "c", "dart", "dart");
    ext("Zig", "c", "zig", "zig zon");
    ext("Groovy", "c", "groovy", "groovy gvy gy gradle");
    ext("Objective-C", "c", "objc", "m mm");
    ext("Protocol Buffers", "c", "proto", "proto");
    ext("Solidity", "c", "solidity", "sol");
    ext("GLSL", "c", "glsl", "glsl vert frag geom comp tesc tese hlsl wgsl metal shader");
    ext("CUDA", "c", "c", "cu cuh");
    ext("D", "c", "d", "d di");
    ext("Vala", "c", "cs", "vala vapi");
    ext("Haxe", "c", "haxe", "hx hxml");
    ext("Verilog", "c", "verilog", "v vh sv svh");
    ext("OpenSCAD", "c", "c", "scad");
    ext("Thrift", "c", "thrift", "thrift");
    ext("Prisma", "c", "prisma", "prisma");
    ext("F#", "fsharp", "fsharp", "fs fsi fsx");
    ext("OCaml", "ml", "ocaml", "ml mli sml");
    ext("Pascal", "pascal", "pascal", "pas dpr lpr pp");
    ext("HCL", "hcl", "hcl", "tf tfvars hcl");
    ext("Nix", "nix", "nix", "nix");
    ext("GraphQL", "hashes", "graphql", "graphql gql graphqls");
    ext("Ruby", "ruby", "ruby", "rb rake gemspec ru rbw podspec");
    ext("Perl", "hashes", "perl", "pl pm pod");
    ext("R", "hashes", "r", "r rprofile");
    ext("Julia", "julia", "julia", "jl");
    ext("Elixir", "hashes", "elixir", "ex exs");
    ext("Erlang", "percent", "erlang", "erl hrl escript");
    ext("Nim", "hashes", "nim", "nim nims nimble");
    ext("Crystal", "hashes", "crystal", "cr");
    ext("Tcl", "hashes", "tcl", "tcl tk");
    ext("PowerShell", "powershell", "powershell", "ps1 psm1 psd1");
    ext("Batch", "batch", "batch", "bat cmd");
    ext("AWK", "hashes", "awk", "awk");
    ext("Makefile", "hashes", "make", "mk mak make");
    ext("Dockerfile", "hashes", "docker", "dockerfile containerfile");
    ext("CMake", "hashes", "cmake", "cmake");
    ext("GDScript", "hashes", "gdscript", "gd");
    ext("CoffeeScript", "coffee", "coffee", "coffee litcoffee");
    ext("SQL", "sql", "sql", "sql psql pgsql mysql ddl dml plsql hql cql");
    ext("Lua", "lua", "lua", "lua luau rockspec");
    ext("Haskell", "haskell", "haskell", "hs lhs hsc");
    ext("Elm", "haskell", "elm", "elm");
    ext("PureScript", "haskell", "haskell", "purs");
    ext("Ada", "dashes", "ada", "adb ads ada");
    ext("VHDL", "vhdl", "vhdl", "vhd vhdl");
    ext("Clojure", "lisp", "clojure", "clj cljs cljc edn bb");
    ext("Lisp", "lisp", "lisp", "lisp lsp cl el scm ss rkt sld fnl");
    ext("Assembly", "asm", "", "asm s nasm inc");
    ext("LaTeX", "tex", "", "tex sty cls ltx bib dtx");
    ext("Fortran", "fortran", "fortran", "f f90 f95 f03 f08 for ftn");
    ext("Visual Basic", "basic", "basic", "vb vbs bas vba");
    ext("Vim Script", "vim", "vim", "vim vimrc");
    ext("Graphviz", "dot", "dot", "dot gv");
    ext("Mermaid", "mermaid", "mermaid", "mmd mermaid");
    ext("PlantUML", "plantuml", "plantuml", "puml plantuml iuml");
    ext("Diff", "diff", "", "diff patch rej");
    ext(
        "Ignore",
        "ignore",
        "",
        "gitignore dockerignore npmignore eslintignore prettierignore hgignore");
    named("Dockerfile", "hashes", "docker", "dockerfile containerfile");
    named("Makefile", "hashes", "make", "makefile gnumakefile bsdmakefile");
    named("CMake", "hashes", "cmake", "cmakelists.txt");
    named(
        "Ruby",
        "ruby",
        "ruby",
        "gemfile rakefile podfile vagrantfile guardfile brewfile fastfile appfile "
            + "berksfile capfile");
    named("Groovy", "c", "groovy", "jenkinsfile");
    named(
        "Python",
        "hash",
        "python",
        "build build.bazel workspace workspace.bazel tiltfile sconstruct "
            + "sconscript snakefile");
    named(
        "Shell",
        "hash",
        "shell",
        ".bashrc .bash_profile .bash_logout .profile .zshrc .zprofile .zshenv "
            + ".zlogin .kshrc pkgbuild apkbuild");
    named(
        "Ignore",
        "ignore",
        "",
        ".gitignore .dockerignore .npmignore .eslintignore .prettierignore "
            + ".hgignore .gitattributes .gitmodules codeowners");
    named(
        "Config",
        "hash",
        "",
        ".env .editorconfig .gitconfig .npmrc .yarnrc .curlrc .wgetrc .inputrc "
            + "procfile .flake8 .pylintrc");
    named(
        "JSON",
        "json",
        "",
        ".babelrc .eslintrc .prettierrc .jshintrc .swcrc composer.lock flake.lock");
    named("Go Module", "c", "go", "go.mod go.work");
    named("Plain Text", "none", "", "license licence copying readme authors notice changelog");
  }

  /**
   * The language of a file name ({@code foo.rb}, {@code Dockerfile}, {@code .env.local}), if the
   * catalog has it.
   */
  static Optional<Languages.Language> of(String fileName) {
    var name = fileName.toLowerCase(Locale.ROOT);
    var whole = BY_NAME.get(name);
    if (whole != null) {
      return Optional.of(whole);
    }
    if (name.startsWith(".env.")
        || name.startsWith("dockerfile.")
        || name.startsWith("containerfile.")) {
      return Optional.ofNullable(BY_NAME.get(name.substring(0, name.indexOf('.', 1))));
    }
    int dot = name.lastIndexOf('.');
    return dot < 0
        ? Optional.empty()
        : Optional.ofNullable(BY_EXTENSION.get(name.substring(dot + 1)));
  }

  /**
   * The file name a code fence's word stands for, when the word is not an extension: {@code csharp}
   * as C#.
   */
  static Optional<String> fence(String word) {
    return Optional.ofNullable(
        switch (word) {
          case "csharp", "c#" -> "x.cs";
          case "fsharp", "f#" -> "x.fs";
          case "objective-c", "objectivec", "objc" -> "x.m";
          case "protobuf" -> "x.proto";
          case "solidity" -> "x.sol";
          case "ocaml" -> "x.ml";
          case "delphi", "pascal", "objectpascal" -> "x.pas";
          case "terraform" -> "x.tf";
          case "ruby" -> "x.rb";
          case "perl" -> "x.pl";
          case "julia" -> "x.jl";
          case "elixir" -> "x.ex";
          case "erlang" -> "x.erl";
          case "crystal" -> "x.cr";
          case "powershell", "pwsh", "posh" -> "x.ps1";
          case "batch", "dosbatch", "bat" -> "x.bat";
          case "dockerfile", "docker", "containerfile" -> "Dockerfile";
          case "makefile", "make" -> "Makefile";
          case "coffeescript" -> "x.coffee";
          case "postgres",
              "postgresql",
              "sqlite",
              "tsql",
              "mssql",
              "mariadb",
              "bigquery",
              "snowflake" ->
              "x.sql";
          case "haskell" -> "x.hs";
          case "clojure" -> "x.clj";
          case "elisp", "emacs-lisp", "scheme", "racket", "commonlisp", "common-lisp" -> "x.lisp";
          case "assembly", "x86asm", "armasm" -> "x.asm";
          case "latex", "bibtex" -> "x.tex";
          case "fortran" -> "x.f90";
          case "vbnet", "vb.net", "vbscript", "visualbasic" -> "x.vb";
          case "viml", "vimscript" -> "x.vim";
          case "graphviz" -> "x.dot";
          case "plantuml" -> "x.puml";
          case "gdscript", "godot" -> "x.gd";
          case "verilog", "systemverilog" -> "x.sv";
          case "hcl" -> "x.hcl";
          case "dotenv", "env" -> ".env";
          case "gitignore", "ignore" -> ".gitignore";
          case "vue",
              "svelte",
              "astro",
              "erb",
              "jinja",
              "jinja2",
              "django",
              "twig",
              "liquid",
              "handlebars" ->
              "x.html";
          case "gradle" -> "x.gradle";
          case "starlark", "bazel" -> "BUILD";
          default -> null;
        });
  }

  /**
   * The TextMate root scope of a catalog language whose name does not make it: {@code source.cs}
   * for C#.
   */
  static Optional<String> scope(String name) {
    return Optional.ofNullable(
        switch (name) {
          case "C#" -> "source.cs";
          case "F#" -> "source.fsharp";
          case "Objective-C" -> "source.objc";
          case "Protocol Buffers" -> "source.proto";
          case "Visual Basic" -> "source.vbnet";
          case "Vim Script" -> "source.viml";
          case "Graphviz" -> "source.dot";
          case "LaTeX" -> "text.tex.latex";
          case "Go Module" -> "go.mod";
          case "Ignore" -> "source.ignore";
          case "Assembly" -> "source.asm";
          default -> null;
        });
  }
}
