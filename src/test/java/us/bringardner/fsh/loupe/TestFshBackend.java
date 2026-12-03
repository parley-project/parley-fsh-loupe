/**
 * <PRE>
 *
 * Copyright Tony Bringardner 1998, 2026 <A href="http://bringardner.com/tony">Tony Bringardner</A>
 *
 *
 *   Licensed under the Apache License, Version 2.0 (the "License");
 *   you may not use this file except in compliance with the License.
 *   You may obtain a copy of the License at
 *
 *       <A href="http://www.apache.org/licenses/LICENSE-2.0">http://www.apache.org/licenses/LICENSE-2.0</A>
 *
 *   Unless required by applicable law or agreed to in writing, software
 *   distributed under the License is distributed on an "AS IS" BASIS,
 *   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *   See the License for the specific language governing permissions and
 *   limitations under the License.
 *  </PRE>
 *
 *
 *	@author Tony Bringardner
 *
 *
 */
package us.bringardner.fsh.loupe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import us.bringardner.parley.loupe.LoupeConnection;
import us.bringardner.parley.loupe.LoupeEndpoint;
import us.bringardner.parley.loupe.LoupeException;
import us.bringardner.parley.loupe.protocol.EvaluateResult;
import us.bringardner.parley.loupe.protocol.FramesResult;
import us.bringardner.parley.loupe.protocol.Hello;
import us.bringardner.parley.loupe.protocol.Loupe;
import us.bringardner.parley.loupe.protocol.ScopesResult;
import us.bringardner.parley.loupe.protocol.Value;
import us.bringardner.parley.loupe.protocol.VariablesResult;

/** An fsh script debugged through the adapter, with a raw Loupe client the way an IDE would. */
public class TestFshBackend {

	static final String SCRIPT = String.join("\n",
			"greet() {",						// 1
			"  local who=$1",					// 2
			"  echo \"hello $who\"",			// 3
			"}",								// 4
			"count=0",							// 5
			"for i in 1 2 3; do",				// 6
			"  count=$((count + i))",			// 7
			"done",								// 8
			"arr=(a b c)",						// 9
			"greet world",						// 10
			"echo \"done $count\"",				// 11
			"");

	private ServerSocket server;
	private Socket clientSocket;
	private Socket adapterSocket;
	private LoupeConnection adapter;
	private LoupeConnection client;
	private final BlockingQueue<Map<String,Object>> events = new LinkedBlockingQueue<>();
	private final List<String> output = new ArrayList<>();

	@BeforeEach
	public void connect() throws Exception {
		// (sockets: a PipedInputStream fails with "Write end dead" once the thread that wrote to it, a
		// script's, has ended)
		server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
		// the client socket stays open for the whole test (closed in disconnect): closing it here, as a
		// try-with-resources did, closes the connection before hello is sent
		clientSocket = new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort());
		adapterSocket = server.accept();
		adapter = LoupeConnection.serve(FshAdapterMain::handler, adapterSocket.getInputStream(), adapterSocket.getOutputStream());
		client = LoupeConnection.open(new LoupeEndpoint.Handler() {
			@Override
			public CompletableFuture<Object> request(String method, String target, Object params) {
				throw new LoupeException(LoupeException.UNKNOWN_METHOD, method);
			}

			@SuppressWarnings("unchecked")
			@Override
			public void event(String event, String target, Object params) {
				Map<String,Object> m = new LinkedHashMap<>((Map<String,Object>) params);
				m.put("event", event);
				events.add(m);
			}
		}, clientSocket.getInputStream(), clientSocket.getOutputStream());
		call("hello", null, new Hello().setProtocols(List.of("loupe/1")).setFeatures(List.of(Loupe.FEATURE_SNAPSHOT)).toJson());
	}

	/** Closes everything connect opened, even when connect failed part way. */
	@AfterEach
	public void disconnect() throws Exception {
		if( client != null ) {
			client.close();
		}
		if( adapter != null ) {
			adapter.close();
		}
		for(AutoCloseable c : new AutoCloseable[] {clientSocket, adapterSocket, server}) {
			if( c != null ) {
				c.close();
			}
		}
	}

	@SuppressWarnings("unchecked")
	private Map<String,Object> call(String method, String target, Object params) throws Exception {
		return (Map<String,Object>) client.getEndpoint().request(method, target, params).get(20, TimeUnit.SECONDS);
	}

	private Map<String,Object> t1(String method, Object params) throws Exception {
		return call(method, "t1", params);
	}

	private Map<String,Object> next(String event, String state) throws Exception {
		for(;;) {
			Map<String,Object> e = events.poll(20, TimeUnit.SECONDS);
			assertTrue(e != null, "no "+event+" "+state+"; output so far "+output);
			if( e.get("event").equals("output")) {
				output.add(e.get("category")+": "+e.get("text"));
			}
			if( e.get("event").equals(event) && (state == null || state.equals(e.get("state")))) {
				return e;
			}
		}
	}

	private void launch(boolean startPaused) throws Exception {
		call("launch", null, Map.of("target", "t1", "startPaused", startPaused,
				"args", Map.of("source", SCRIPT, "name", "demo.fsh")));
	}

	private void breakpoint(String id, int line, String condition) throws Exception {
		Map<String,Object> p = new LinkedHashMap<>();
		p.put("id", id);
		p.put("where", Map.of("source", Map.of("path", "demo.fsh"), "line", line));
		if( condition != null ) {
			p.put("condition", condition);
		}
		t1("addBreakpoint", p);
		next("breakpointStatus", null);
	}

	private FramesResult frames() throws Exception {
		return FramesResult.fromJson(t1("frames", Map.of("thread", 1, "start", 0)));
	}

	private Value variable(String name) throws Exception {
		String frame = frames().getFrames().get(0).getId();
		VariablesResult v = VariablesResult.fromJson(t1("locals", Map.of("frame", frame, "start", 0)));
		return v.getVariables().stream().filter(x -> x.getName().equals(name)).findFirst().get().getValue();
	}

	@Test
	public void rejectsALaunchWithNoScript() throws Exception {
		ExecutionException e = assertThrows(ExecutionException.class,
				()->call("launch", null, Map.of("target", "t1", "args", Map.of("name", "x"))));
		assertTrue(e.getCause().getMessage().contains("script or a source"), e.getCause().getMessage());
	}

	@Test
	public void debugsAScript() throws Exception {
		launch(true);
		Map<String,Object> entry = next("targetState", "paused");
		assertEquals("entry", entry.get("reason"));
		assertEquals(1, frames().getTotal());

		breakpoint("loop", 7, "[ $i -eq 2 ]");
		breakpoint("fn", 3, null);
		t1("resume", Map.of());
		next("targetState", "running");
		Map<String,Object> stop = next("targetState", "paused");
		assertEquals("breakpoint", stop.get("reason"));
		assertEquals(List.of("loop"), stop.get("breakpoints"));
		assertEquals(7, frames().getFrames().get(0).getLine());
		assertEquals("demo.fsh", frames().getFrames().get(0).getSource().getName());

		// the first pass has added 1; this one hasn't run yet
		assertEquals("1", variable("count").getV());
		assertEquals("2", variable("i").getV());
		String frame = frames().getFrames().get(0).getId();
		assertEquals("1", EvaluateResult.fromJson(t1("evaluate", Map.of("expression", "count", "frame", frame))).getValue().getV());
		assertEquals("30", EvaluateResult.fromJson(t1("evaluate", Map.of("expression", "$((count * 30))", "frame", frame))).getValue().getV());
		ExecutionException e = assertThrows(ExecutionException.class,
				()->t1("evaluate", Map.of("expression", "nothing_here", "frame", frame)));
		assertTrue(e.getCause().getMessage().contains("not set"), e.getCause().getMessage());
		Map<String,Object> c = t1("completions", Map.of("text", "co", "offset", 2, "frame", frame));
		assertEquals("count", ((Map<?,?>) ((List<?>) c.get("items")).get(0)).get("label"));
		ScopesResult scopes = ScopesResult.fromJson(t1("scopes", Map.of("frame", frame)));
		assertEquals(List.of("variables", "arguments", "environment"),
				List.of(scopes.getScopes().get(0).getName(), scopes.getScopes().get(1).getName(), scopes.getScopes().get(2).getName()));

		// change a variable: the loop adds 2 to it
		t1("setVariable", Map.of("id", scopes.getScopes().get(0).getId(), "name", "count", "value", "100"));
		t1("step", Map.of("kind", "over"));
		next("targetState", "paused");
		assertEquals("102", EvaluateResult.fromJson(t1("evaluate", Map.of("expression", "count",
				"frame", frames().getFrames().get(0).getId()))).getValue().getV());

		// on to the call: a second frame, in the function
		t1("removeBreakpoint", Map.of("id", "loop"));
		t1("resume", Map.of());
		stop = next("targetState", "paused");
		assertEquals(List.of("fn"), stop.get("breakpoints"));
		FramesResult f = frames();
		assertEquals(2, f.getTotal());
		assertEquals("greet", f.getFrames().get(0).getName());
		assertEquals(3, f.getFrames().get(0).getLine());
		assertEquals("main", f.getFrames().get(1).getName());
		assertEquals(10, f.getFrames().get(1).getLine());
		assertEquals("world", variable("who").getV());

		// the array is a value with parts
		// (the top frame is greet, but fsh has one set of variables)
		Value arr = variable("arr");
		assertEquals(Value.ARRAY, arr.getT());
		assertEquals(3, arr.getSize());
		VariablesResult items = VariablesResult.fromJson(t1("children", Map.of("id", arr.getId())));
		assertEquals("b", items.getVariables().get(1).getValue().getV());

		// out of the function: back in main, at the next command
		t1("step", Map.of("kind", "out"));
		next("targetState", "paused");
		f = frames();
		assertEquals(1, f.getTotal());
		assertEquals(11, f.getFrames().get(0).getLine());

		t1("resume", Map.of());
		Map<String,Object> end = next("targetState", "terminated");
		assertEquals(0L, end.get("exitCode"));
		assertTrue(output.contains("stdout: hello world\n"), output.toString());
		assertTrue(output.contains("stdout: done 105\n"), output.toString());
	}

	@Test
	public void runsToTheEndWhenNotStartedPaused() throws Exception {
		launch(false);
		Map<String,Object> end = next("targetState", "terminated");
		assertEquals(0L, end.get("exitCode"));
		assertTrue(output.contains("stdout: done 6\n"), output.toString());
	}

	/** env: the script runs with those variables (exported), and FSH_ENV's file first, as fsh script. */
	@Test
	public void runsWithTheEnvironmentGivenAndFshEnvFirst() throws Exception {
		java.nio.file.Path rc = java.nio.file.Files.createTempFile("fsh-env", ".fsh");
		try {
			java.nio.file.Files.writeString(rc, "greet() { echo \"hello $WHO\"; }\n");
			String script = "greet\nsh -c 'echo child $WHO'\n";
			call("launch", null, Map.of("target", "t1", "startPaused", false,
					"args", Map.of("source", script, "name", "env.fsh",
							"env", Map.of("WHO", "tony", "FSH_ENV", rc.toString()))));
			Map<String,Object> end = next("targetState", "terminated");
			assertEquals(0L, end.get("exitCode"), output.toString());
			assertTrue(output.contains("stdout: hello tony\n"), output.toString());
			// exported: a program the script runs has it
			assertTrue(String.join("", output).contains("child tony"), output.toString());
		} finally {
			java.nio.file.Files.deleteIfExists(rc);
		}
	}

	@Test
	public void terminateEndsAStoppedScript() throws Exception {
		launch(true);
		next("targetState", "paused");
		t1("terminate", Map.of());
		Map<String,Object> end = next("targetState", "terminated");
		assertEquals("kill", end.get("reason"));
	}

	@Test
	public void logMessagesAndHitCounts() throws Exception {
		launch(true);
		next("targetState", "paused");
		Map<String,Object> p = new LinkedHashMap<>();
		p.put("id", "log");
		p.put("where", Map.of("source", Map.of("path", "demo.fsh"), "line", 7));
		p.put("logMessage", "i is $i");
		t1("addBreakpoint", p);
		next("breakpointStatus", null);
		t1("resume", Map.of());
		next("targetState", "terminated");
		assertEquals(1, output.stream().filter(o -> o.equals("console: i is 1\n")).count(), output.toString());
		assertEquals(1, output.stream().filter(o -> o.equals("console: i is 3\n")).count(), output.toString());
	}

	@Test
	public void aHitCountStopsAtThatHitAndAfter() throws Exception {
		launch(true);
		next("targetState", "paused");
		Map<String,Object> p = new LinkedHashMap<>();
		p.put("id", "third");
		p.put("where", Map.of("source", Map.of("path", "demo.fsh"), "line", 7));
		p.put("hitCount", 2);
		t1("addBreakpoint", p);
		next("breakpointStatus", null);
		t1("resume", Map.of());
		next("targetState", "running");
		Map<String,Object> stop = next("targetState", "paused");
		assertEquals("breakpoint", stop.get("reason"));
		assertEquals("1", variable("count").getV());
		t1("resume", Map.of());
		next("targetState", "running");
		// (the hit after it stops too)
		next("targetState", "paused");
		assertEquals("3", variable("count").getV());
		t1("resume", Map.of());
		next("targetState", "terminated");
	}

	/** A breakpoint belongs to a file: the same line of a sourced file is not the main script's breakpoint. */
	@Test
	public void aBreakpointIsForItsFile() throws Exception {
		java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("fsh-bp");
		try {
			java.nio.file.Path lib = dir.resolve("lib.fsh");
			java.nio.file.Path main = dir.resolve("main.fsh");
			java.nio.file.Files.writeString(lib, "p=1\nq=2\nr=3\ns=4\n");
			java.nio.file.Files.writeString(main, "a=1\nb=2\n. "+lib+"\nc=3\nd=4\n");
			call("launch", null, Map.of("target", "t1", "startPaused", true, "args", Map.of("script", main.toString())));
			next("targetState", "paused");
			// the main script's line 4 (c=3), and the sourced file's line 4 (s=4), which runs first
			for(Object[] bp : new Object[][] {{"main4", main.toString()}, {"lib4", lib.toString()}}) {
				Map<String,Object> p = new LinkedHashMap<>();
				p.put("id", bp[0]);
				p.put("where", Map.of("source", Map.of("path", bp[1]), "line", 4));
				t1("addBreakpoint", p);
				next("breakpointStatus", null);
			}
			t1("resume", Map.of());
			next("targetState", "running");
			Map<String,Object> stop = next("targetState", "paused");
			assertEquals(List.of("lib4"), stop.get("breakpoints"));
			assertEquals("lib.fsh", frames().getFrames().get(0).getSource().getName());
			t1("resume", Map.of());
			next("targetState", "running");
			stop = next("targetState", "paused");
			assertEquals(List.of("main4"), stop.get("breakpoints"));
			assertEquals("main.fsh", frames().getFrames().get(0).getSource().getName());
			t1("resume", Map.of());
			next("targetState", "terminated");
		} finally {
			java.nio.file.Files.deleteIfExists(dir.resolve("lib.fsh"));
			java.nio.file.Files.deleteIfExists(dir.resolve("main.fsh"));
			java.nio.file.Files.deleteIfExists(dir);
		}
	}
}
