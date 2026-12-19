package com.rsmaxwell.diaries.responder;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 0086-FEAT (M9): collects every formatted log line (with any exception text) while open, so tests
 * can check that no password appears in the logs. log4j-core is only on the runtime classpath, so the
 * appender is attached through reflection and a dynamic proxy (no new test dependency).
 */
public final class LogCapture implements AutoCloseable {

	private final List<String> lines = Collections.synchronizedList(new ArrayList<>());
	private final Object rootConfig;
	private final Object context;
	private final String name = "capture-" + System.nanoTime();

	public LogCapture() throws Exception {
		Class<?> logManager = Class.forName("org.apache.logging.log4j.LogManager");
		context = logManager.getMethod("getContext", boolean.class).invoke(null, false);
		Object configuration = context.getClass().getMethod("getConfiguration").invoke(context);
		Class<?> appenderType = Class.forName("org.apache.logging.log4j.core.Appender");
		Object appender = Proxy.newProxyInstance(appenderType.getClassLoader(), new Class<?>[] { appenderType },
				(proxy, method, args) -> switch (method.getName()) {
				case "append" -> {
					record(args[0]);
					yield null;
				}
				case "getName" -> name;
				case "isStarted" -> true;
				case "isStopped" -> false;
				case "ignoreExceptions" -> true;
				case "getState" -> Enum.valueOf((Class) Class.forName("org.apache.logging.log4j.core.LifeCycle$State"), "STARTED");
				case "hashCode" -> System.identityHashCode(proxy);
				case "equals" -> proxy == args[0];
				case "toString" -> name;
				default -> null;
				});
		rootConfig = configuration.getClass().getMethod("getRootLogger").invoke(configuration);
		Class<?> level = Class.forName("org.apache.logging.log4j.Level");
		Class<?> filter = Class.forName("org.apache.logging.log4j.core.Filter");
		rootConfig.getClass().getMethod("addAppender", appenderType, level, filter).invoke(rootConfig, appender,
				level.getField("ALL").get(null), null);
		context.getClass().getMethod("updateLoggers").invoke(context);
	}

	private void record(Object event) throws Exception {
		Object message = event.getClass().getMethod("getMessage").invoke(event);
		StringBuilder line = new StringBuilder(String.valueOf(message.getClass().getMethod("getFormattedMessage").invoke(message)));
		Object thrown = event.getClass().getMethod("getThrown").invoke(event);
		for (Throwable t = (Throwable) thrown; t != null; t = t.getCause()) {
			line.append(" | ").append(t);
		}
		lines.add(line.toString());
	}

	public List<String> lines() {
		return List.copyOf(lines);
	}

	public void assertNoneContain(String... secrets) {
		for (String line : lines()) {
			for (String secret : secrets) {
				if (line.contains(secret)) {
					throw new AssertionError("a log line contains a secret: " + line.replace(secret, "<SECRET>"));
				}
			}
		}
	}

	@Override
	public void close() throws Exception {
		Method remove = rootConfig.getClass().getMethod("removeAppender", String.class);
		remove.invoke(rootConfig, name);
		context.getClass().getMethod("updateLoggers").invoke(context);
	}
}
