/*
 * Copyright (C) 2026 Peter Paul Bakker - Rabobank
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.rabobank.cme.rps;

import io.github.rabobank.cme.Gauge;
import io.github.rabobank.cme.Logger;
import io.github.rabobank.cme.StandardOut;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.SimpleRemapper;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpringRequestsInFlightTest implements Opcodes {

    private static final String DISPATCHER_SERVLET = "org/springframework/web/servlet/DispatcherServlet";

    @Test
    void countsRequestWhileItIsBeingHandled() throws Exception {
        Method doService = transformedDoService(true);
        List<Integer> seen = new ArrayList<>();
        Runnable request = () -> seen.add(SpringRequestRPS.requestsInFlight());

        doService.invoke(newInstance(doService), request, 1L);

        assertEquals(List.of(1), seen);
        assertEquals(0, SpringRequestRPS.requestsInFlight());
    }

    @Test
    void countsOverlappingRequests() throws Exception {
        Method doService = transformedDoService(true);
        Object servlet = newInstance(doService);
        List<Integer> seen = new ArrayList<>();
        Runnable inner = () -> seen.add(SpringRequestRPS.requestsInFlight());
        Runnable outer = () -> {
            invoke(doService, servlet, inner);
            seen.add(SpringRequestRPS.requestsInFlight());
        };

        doService.invoke(servlet, outer, 1L);

        assertEquals(List.of(2, 1), seen);
        assertEquals(0, SpringRequestRPS.requestsInFlight());
    }

    private static void invoke(Method doService, Object servlet, Runnable request) {
        try {
            doService.invoke(servlet, request, 1L);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void countsDownWhenRequestThrows() throws Exception {
        Method doService = transformedDoService(true);
        Runnable request = () -> {
            throw new IllegalStateException("request failed");
        };

        InvocationTargetException thrown = assertThrows(InvocationTargetException.class,
                () -> doService.invoke(newInstance(doService), request, 1L));

        assertEquals("request failed", thrown.getCause().getMessage());
        assertEquals(0, SpringRequestRPS.requestsInFlight());
    }

    @Test
    void doesNotCountWhenNotEnabled() throws Exception {
        Method doService = transformedDoService(false);
        List<Integer> seen = new ArrayList<>();
        Runnable request = () -> seen.add(SpringRequestRPS.requestsInFlight());

        doService.invoke(newInstance(doService), request, 1L);

        assertEquals(List.of(0), seen);
    }

    @Test
    void noGaugeUntilTheFirstRequestIsCounted() throws Exception {
        forgetRequests();
        Method doService = transformedDoService(true);
        assertEquals(List.of(), SpringRequestRPS.requestsInFlightGauges());

        doService.invoke(newInstance(doService), (Runnable) () -> { }, 1L);

        assertEquals(List.of("requests_in_flight"), SpringRequestRPS.requestsInFlightGauges().stream()
                .map(Gauge::name)
                .collect(Collectors.toList()));
    }

    @Test
    void transformedClassPassesVerificationWhenAParameterSlotIsReused() throws Exception {
        Method doService = transformed(dispatcherServletReusingParameterSlot())
                .getDeclaredMethod("doService", Runnable.class, long.class);
        List<Integer> seen = new ArrayList<>();

        doService.invoke(newInstance(doService), (Runnable) () -> seen.add(SpringRequestRPS.requestsInFlight()), 1L);

        assertEquals(List.of(1), seen);
        assertEquals(0, SpringRequestRPS.requestsInFlight());
    }

    @Test
    void countsDownOnceOnEveryExitOfACompiledMethod() throws Exception {
        Method doService = transformed(compiledDispatcherServlet())
                .getDeclaredMethod("doService", Runnable.class, List.class, int.class);
        Object servlet = newInstance(doService);
        List<String> trace = new ArrayList<>();
        Runnable request = () -> trace.add("in flight " + SpringRequestRPS.requestsInFlight());
        Runnable rejected = () -> {
            throw new IllegalArgumentException("rejected");
        };

        doService.invoke(servlet, request, trace, 0);
        doService.invoke(servlet, request, trace, 1);
        assertThrows(InvocationTargetException.class, () -> doService.invoke(servlet, request, trace, 2));
        doService.invoke(servlet, rejected, trace, 0);

        assertEquals(List.of(
                "in flight 1", "end", "finally",
                "in flight 1", "early return", "finally",
                "in flight 1", "finally",
                "caught", "finally"), trace);
        assertEquals(0, SpringRequestRPS.requestsInFlight());
    }

    @Test
    void noGaugeAndAWarningWhenThereIsNoDoServiceToInstrument() throws Exception {
        forgetRequests();

        String output = StandardOut.capture(() -> new SpringRequestRPS.SpringRequestRpsTransformer(true)
                .transform(null, DISPATCHER_SERVLET, null, null, dispatcherServletWithAbstractDoService()));

        assertEquals(List.of(), SpringRequestRPS.requestsInFlightGauges());
        assertTrue(output.contains("requests_in_flight is not sent"), output);
    }

    @Test
    void logsAndLeavesClassUnchangedWhenItCannotBeRead() {
        Logger.enableDebug();
        byte[] tooNew = dispatcherServlet();
        tooNew[7] = 99; // class file major version
        List<byte[]> result = new ArrayList<>();

        String output = StandardOut.capture(() -> result.add(new SpringRequestRPS.SpringRequestRpsTransformer(true)
                .transform(null, DISPATCHER_SERVLET, null, null, tooNew)));

        assertNull(result.get(0));
        assertTrue(output.contains("Failed to transform class " + DISPATCHER_SERVLET), output);
        assertTrue(output.contains("\tat org.objectweb.asm.ClassReader"), output);
    }

    private static void forgetRequests() throws Exception {
        Field seen = SpringRequestRPS.class.getDeclaredField("REQUEST_SEEN");
        seen.setAccessible(true);
        ((AtomicBoolean) seen.get(null)).set(false);
    }

    private static Object newInstance(Method method) throws Exception {
        return method.getDeclaringClass().getDeclaredConstructor().newInstance();
    }

    private static Method transformedDoService(boolean trackInFlight) throws Exception {
        return transformed(dispatcherServlet(), trackInFlight).getDeclaredMethod("doService", Runnable.class, long.class);
    }

    private static Class<?> transformed(byte[] original) {
        return transformed(original, true);
    }

    private static Class<?> transformed(byte[] original, boolean trackInFlight) {
        byte[] bytes = new SpringRequestRPS.SpringRequestRpsTransformer(trackInFlight)
                .transform(null, DISPATCHER_SERVLET, null, null, original);
        return new SpringRequestRpsTransformerTest.TestClassLoader()
                .define(DISPATCHER_SERVLET.replace('/', '.'), bytes);
    }

    private static byte[] compiledDispatcherServlet() throws IOException {
        String fixture = Type.getInternalName(BranchingDispatcher.class);
        try (InputStream bytes = BranchingDispatcher.class.getResourceAsStream("BranchingDispatcher.class")) {
            ClassWriter cw = new ClassWriter(0);
            new ClassReader(bytes).accept(new ClassRemapper(cw, new SimpleRemapper(fixture, DISPATCHER_SERVLET)), 0);
            return cw.toByteArray();
        }
    }

    // like dispatcherServlet(), but stores an int in the slot of the first parameter after its last use
    private static byte[] dispatcherServletReusingParameterSlot() {
        return dispatcherServlet(true);
    }

    private static byte[] dispatcherServletWithAbstractDoService() {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(V11, ACC_PUBLIC | ACC_ABSTRACT, DISPATCHER_SERVLET, null, "java/lang/Object", null);
        cw.visitMethod(ACC_PUBLIC | ACC_ABSTRACT, "doService", "(Ljava/lang/Runnable;J)V", null, null).visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    // public void doService(Runnable request, long ignored) { request.run(); }
    private static byte[] dispatcherServlet() {
        return dispatcherServlet(false);
    }

    private static byte[] dispatcherServlet(boolean reuseParameterSlot) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(V11, ACC_PUBLIC, DISPATCHER_SERVLET, null, "java/lang/Object", null);

        MethodVisitor ctor = cw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(ALOAD, 0);
        ctor.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        MethodVisitor mv = cw.visitMethod(ACC_PUBLIC, "doService", "(Ljava/lang/Runnable;J)V", null, null);
        mv.visitCode();
        mv.visitVarInsn(ALOAD, 1);
        mv.visitMethodInsn(INVOKEINTERFACE, "java/lang/Runnable", "run", "()V", true);
        if (reuseParameterSlot) {
            mv.visitInsn(ICONST_0);
            mv.visitVarInsn(ISTORE, 1);
        }
        mv.visitInsn(RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }
}
