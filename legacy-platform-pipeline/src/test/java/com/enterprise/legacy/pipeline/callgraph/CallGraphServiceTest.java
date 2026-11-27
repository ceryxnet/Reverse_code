package com.enterprise.legacy.pipeline.callgraph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

class CallGraphServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void buildsSourceCallGraphAndDetectsCycle() throws Exception {
        Path source = tempDir.resolve("source");
        Files.createDirectories(source);
        Files.writeString(source.resolve("A.java"),
                """
                package com.example;
                public class A {
                    public void a() { b(); }
                    public void b() { a(); }
                    public void unused() {}
                }
                """, StandardCharsets.UTF_8);

        CallGraphSummary summary =
                new CallGraphService().discover(source, tempDir.resolve("output"));

        assertEquals(1, summary.javaFiles());
        assertEquals(3, summary.methods());
        assertEquals(2, summary.resolvedEdges());
        assertTrue(summary.cyclicComponents() >= 1);
        assertTrue(summary.deadCodeCandidates() >= 1);

        String jsonl = Files.readString(
                tempDir.resolve("output/source.callgraph.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"kind\":\"CALL_EDGE\""));
        assertTrue(jsonl.contains("\"resolution\":\"RESOLVED\""));
    }

    @Test
    void parsesJarBytecodeWithAsm() throws Exception {
        Path source = tempDir.resolve("source");
        Files.createDirectories(source);
        Path jar = source.resolve("fixture.jar");

        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "com/example/Fixture",
                null, "java/lang/Object", null);
        MethodVisitor constructor = writer.visitMethod(
                Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL,
                "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(1, 1);
        constructor.visitEnd();

        MethodVisitor execute = writer.visitMethod(
                Opcodes.ACC_PUBLIC, "execute", "()V", null, null);
        execute.visitCode();
        execute.visitVarInsn(Opcodes.ALOAD, 0);
        execute.visitMethodInsn(Opcodes.INVOKEVIRTUAL,
                "com/example/Fixture", "helper", "()V", false);
        execute.visitInsn(Opcodes.RETURN);
        execute.visitMaxs(1, 1);
        execute.visitEnd();

        MethodVisitor helper = writer.visitMethod(
                Opcodes.ACC_PUBLIC, "helper", "()V", null, null);
        helper.visitCode();
        helper.visitInsn(Opcodes.RETURN);
        helper.visitMaxs(0, 1);
        helper.visitEnd();
        writer.visitEnd();

        try (JarOutputStream jarOutput = new JarOutputStream(Files.newOutputStream(jar))) {
            jarOutput.putNextEntry(new JarEntry("com/example/Fixture.class"));
            jarOutput.write(writer.toByteArray());
            jarOutput.closeEntry();
        }

        CallGraphSummary summary =
                new CallGraphService().discover(source, tempDir.resolve("output"));

        assertEquals(1, summary.jarFiles());
        assertTrue(summary.methods() >= 3);
        assertTrue(summary.resolvedEdges() >= 1);
        assertTrue(summary.unresolvedEdges() >= 0);
    }

    @Test
    void rerunUsesShaCheckpoint() throws Exception {
        Path source = tempDir.resolve("source");
        Files.createDirectories(source);
        Path javaFile = source.resolve("A.java");
        Files.writeString(javaFile,
                "public class A { public void run() { run(); } }",
                StandardCharsets.UTF_8);
        Path output = tempDir.resolve("output");
        CallGraphService service = new CallGraphService();

        CallGraphSummary first = service.discover(source, output);
        CallGraphSummary second = service.discover(source, output);

        assertEquals(1, first.javaFiles());
        assertEquals(1, second.unchangedFiles());
    }
}
