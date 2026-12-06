package lotus.pad;

import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Where an agent's {@link lotus.agent.Crew} calls meet the window: each call becomes a {@link Request} the window's
 * update answers ({@link Harness.Asked}), and the call waits for that answer. The window takes the requests with
 * {@link #serve}, a command that runs for the window's life. Engine (OOP): thread-safe, any thread.
 */
class CrewDesk implements lotus.agent.Crew {

    /** How long a call waits for the window before it gives up; one the user answers in a dialog, longer. */
    static final long WAIT_SECONDS = 120, USER_SECONDS = 30 * 60;

    /** A call, and where its answer goes. */
    sealed interface Request {
        /** The session that called. */
        String session();

        /** Where the answer goes, once. */
        CompletableFuture<String> answer();
    }

    /** {@link lotus.agent.Crew#bots}. */
    record ListBots(String session, CompletableFuture<String> answer) implements Request {
    }

    /** {@link lotus.agent.Crew#spawn}. */
    record Spawn(String session, String bot, String title, String prompt, CompletableFuture<String> answer)
            implements Request {
    }

    /** {@link lotus.agent.Crew#status}. */
    record Status(String session, String child, CompletableFuture<String> answer) implements Request {
    }

    /** {@link lotus.agent.Crew#message}. */
    record Message(String session, String child, String text, CompletableFuture<String> answer) implements Request {
    }

    /** {@link lotus.agent.Crew#saveBot}: the fields as the agent gave them. */
    record SaveBot(String session, java.util.Map<String, String> fields, CompletableFuture<String> answer)
            implements Request {
        SaveBot {
            fields = java.util.Map.copyOf(fields);
        }
    }

    /** {@link lotus.agent.Crew#deleteBot}. */
    record DeleteBot(String session, String id, CompletableFuture<String> answer) implements Request {
    }

    private final BlockingQueue<Request> asked = new LinkedBlockingQueue<>();

    /** Hands each request to {@code into} as it comes, for as long as the thread runs. Blocks. */
    void serve(Consumer<Request> into) throws InterruptedException {
        while (true) {
            into.accept(asked.take());
        }
    }

    @Override
    public String bots(String session) {
        return ask(new ListBots(session, new CompletableFuture<>()));
    }

    @Override
    public String spawn(String session, String bot, String title, String prompt) {
        return ask(new Spawn(session, bot, title, prompt, new CompletableFuture<>()));
    }

    @Override
    public String status(String session, String child) {
        return ask(new Status(session, child, new CompletableFuture<>()));
    }

    @Override
    public String message(String session, String child, String text) {
        return ask(new Message(session, child, text, new CompletableFuture<>()));
    }

    @Override
    public String saveBot(String session, java.util.Map<String, String> fields) {
        return ask(new SaveBot(session, fields, new CompletableFuture<>()));
    }

    @Override
    public String deleteBot(String session, String id) {
        return ask(new DeleteBot(session, id, new CompletableFuture<>()));
    }

    private String ask(Request r) {
        Objects.requireNonNull(r.session(), "session");
        asked.add(r);
        boolean user = r instanceof SaveBot || r instanceof DeleteBot;
        try {
            return r.answer().get(user ? USER_SECONDS : WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "Interrupted.";
        } catch (Exception e) {
            return "Lotuspad did not answer: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    /** No desk: calls answer that starting sessions is not available, and serving returns at once. */
    static final CrewDesk NONE = new CrewDesk() {
        @Override
        void serve(Consumer<Request> into) {
        }

        @Override
        public String bots(String session) {
            return lotus.agent.Crew.NONE.bots(session);
        }

        @Override
        public String spawn(String session, String bot, String title, String prompt) {
            return lotus.agent.Crew.NONE.spawn(session, bot, title, prompt);
        }

        @Override
        public String status(String session, String child) {
            return lotus.agent.Crew.NONE.status(session, child);
        }

        @Override
        public String message(String session, String child, String text) {
            return lotus.agent.Crew.NONE.message(session, child, text);
        }

        @Override
        public String saveBot(String session, java.util.Map<String, String> fields) {
            return lotus.agent.Crew.NONE.saveBot(session, fields);
        }

        @Override
        public String deleteBot(String session, String id) {
            return lotus.agent.Crew.NONE.deleteBot(session, id);
        }
    };
}
