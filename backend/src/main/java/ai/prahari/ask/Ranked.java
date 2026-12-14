package ai.prahari.ask;

/** A chunk's position in the corpus and its score in one ranking; higher scores rank first. */
record Ranked(int ordinal, double score) {
}
