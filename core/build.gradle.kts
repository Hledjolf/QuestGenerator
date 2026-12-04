// Game-agnostic plain Java: the quest model, the sidecar reader and the validator. No game API is ever on
// this project's classpath. Compiled for Java 17 so the same code can run on Necesse and be translated.
tasks.withType<JavaCompile> { options.release.set(17) }
