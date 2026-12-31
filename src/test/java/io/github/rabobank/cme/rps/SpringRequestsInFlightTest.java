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
import io.github.rabobank.cme.StandardOut;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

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
    void noGaugeUntilDispatcherServletIsInstrumented() throws Exception {
        forgetInstrumentation();
        assertEquals(List.of(), SpringRequestRPS.requestsInFlightGauges());

        transformedDoService(true);

        assertEquals(List.of("requests_in_flight"), SpringRequestRPS.requestsInFlightGauges().stream()
                .map(Gauge::name)
                .collect(Collectors.toList()));
    }

    @Test
    void noGaugeAndAWarningWhenThereIsNoDoServiceToInstrument() throws Exception {
        forgetInstrumentation();

        String output = StandardOut.capture(() -> new SpringRequestRPS.SpringRequestRpsTransformer(true)
                .transform(null, DISPATCHER_SERVLET, null, null, dispatcherServletWithAbstractDoService()));

        assertEquals(List.of(), SpringRequestRPS.requestsInFlightGauges());
        assertTrue(output.contains("requests_in_flight is not sent"), output);
    }

    @Test
    void logsAndLeavesClassUnchangedWhenItCannotBeRead() {
        byte[] tooNew = dispatcherServlet();
        tooNew[7] = 99; // class file major version
        List<byte[]> result = new ArrayList<>();

        String output = StandardOut.capture(() -> result.add(new SpringRequestRPS.SpringRequestRpsTransformer(true)
                .transform(null, DISPATCHER_SERVLET, null, null, tooNew)));

        assertNull(result.get(0));
        assertTrue(output.contains("Failed to transform class " + DISPATCHER_SERVLET), output);
    }

    private static void forgetInstrumentation() throws Exception {
        Field instrumented = SpringRequestRPS.class.getDeclaredField("IN_FLIGHT_INSTRUMENTED");
        instrumented.setAccessible(true);
        ((AtomicBoolean) instrumented.get(null)).set(false);
    }

    private static Object newInstance(Method method) throws Exception {
        return method.getDeclaringClass().getDeclaredConstructor().newInstance();
    }

    private static Method transformedDoService(boolean trackInFlight) throws Exception {
        byte[] transformed = new SpringRequestRPS.SpringRequestRpsTransformer(trackInFlight)
                .transform(null, DISPATCHER_SERVLET, null, null, dispatcherServlet());
        Class<?> type = new SpringRequestRpsTransformerTest.TestClassLoader()
                .define(DISPATCHER_SERVLET.replace('/', '.'), transformed);
        return type.getDeclaredMethod("doService", Runnable.class, long.class);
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
        mv.visitInsn(RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }
}
