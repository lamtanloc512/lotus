package lotus.studio.application.search;

import lotus.studio.application.Request;

/**
 * Let typing rest {@code millis} before query {@code generation} runs; asking it also stops every
 * search for an older query at once. Answers the generation. Value type.
 */
public record Rest(int generation, long millis) implements Request<Integer> {}
