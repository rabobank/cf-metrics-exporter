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

import java.util.List;

/**
 * Compiled by javac and renamed to DispatcherServlet by the test, to instrument real control flow.
 */
public class BranchingDispatcher {

    public void doService(Runnable request, List<String> trace, int mode) {
        try {
            request.run();
            if (mode == 1) {
                trace.add("early return");
                return;
            }
            if (mode == 2) {
                throw new IllegalStateException("thrown");
            }
            trace.add("end");
        } catch (IllegalArgumentException e) {
            trace.add("caught");
        } finally {
            trace.add("finally");
        }
    }
}
