package com.rsmaxwell.diaries.responder;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.apache.commons.cli.CommandLine;
import org.apache.commons.cli.CommandLineParser;
import org.apache.commons.cli.DefaultParser;
import org.apache.commons.cli.Option;
import org.apache.commons.cli.Options;
import org.eclipse.paho.mqttv5.client.MqttAsyncClient;
import org.eclipse.paho.mqttv5.client.MqttClientPersistence;
import org.eclipse.paho.mqttv5.client.MqttConnectionOptions;
import org.eclipse.paho.mqttv5.client.persist.MemoryPersistence;
import org.eclipse.paho.mqttv5.common.MqttException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.rsmaxwell.diaries.responder.config.Config;
import com.rsmaxwell.diaries.responder.config.DbConfig;
import com.rsmaxwell.diaries.responder.config.DiariesConfig;
import com.rsmaxwell.diaries.responder.config.MqttConfig;
import com.rsmaxwell.diaries.responder.config.User;
import com.rsmaxwell.diaries.responder.dto.FragmentDBDTO;
import com.rsmaxwell.diaries.responder.handlers.AddFragment;
import com.rsmaxwell.diaries.responder.handlers.AddMarquee;
import com.rsmaxwell.diaries.responder.handlers.DeleteFile;
import com.rsmaxwell.diaries.responder.handlers.DeleteImage;
import com.rsmaxwell.diaries.responder.handlers.DeleteFragment;
import com.rsmaxwell.diaries.responder.handlers.DeleteMarquee;
import com.rsmaxwell.diaries.responder.handlers.GetVersion;
import com.rsmaxwell.diaries.responder.handlers.Health;
import com.rsmaxwell.diaries.responder.handlers.ListFiles;
import com.rsmaxwell.diaries.responder.handlers.LockFragment;
import com.rsmaxwell.diaries.responder.handlers.NormaliseDiaries;
import com.rsmaxwell.diaries.responder.handlers.NormaliseFragments;
import com.rsmaxwell.diaries.responder.handlers.NormalisePages;
import com.rsmaxwell.diaries.responder.handlers.Quit;
import com.rsmaxwell.diaries.responder.handlers.RefreshToken;
import com.rsmaxwell.diaries.responder.handlers.Register;
import com.rsmaxwell.diaries.responder.handlers.Signin;
import com.rsmaxwell.diaries.responder.handlers.UnlockFragment;
import com.rsmaxwell.diaries.responder.handlers.UpdateDiary;
import com.rsmaxwell.diaries.responder.handlers.UpdateFragment;
import com.rsmaxwell.diaries.responder.handlers.UpdateMarquee;
import com.rsmaxwell.diaries.responder.handlers.UpdatePage;
import com.rsmaxwell.diaries.responder.handlers.UploadFile;
import com.rsmaxwell.diaries.responder.model.Fragment;
import com.rsmaxwell.diaries.responder.repository.DiaryRepository;
import com.rsmaxwell.diaries.responder.repository.FragmentRepository;
import com.rsmaxwell.diaries.responder.repository.ImageRepository;
import com.rsmaxwell.diaries.responder.repository.MarqueeRepository;
import com.rsmaxwell.diaries.responder.repository.PageRepository;
import com.rsmaxwell.diaries.responder.repository.PersonRepository;
import com.rsmaxwell.diaries.responder.repositoryImpl.DiaryRepositoryImpl;
import com.rsmaxwell.diaries.responder.repositoryImpl.FragmentRepositoryImpl;
import com.rsmaxwell.diaries.responder.repositoryImpl.ImageRepositoryImpl;
import com.rsmaxwell.diaries.responder.repositoryImpl.MarqueeRepositoryImpl;
import com.rsmaxwell.diaries.responder.repositoryImpl.PageRepositoryImpl;
import com.rsmaxwell.diaries.responder.repositoryImpl.PersonRepositoryImpl;
import com.rsmaxwell.diaries.responder.sync.Synchronise;
import com.rsmaxwell.diaries.responder.sync.ManifestPublisherClient;
import com.rsmaxwell.diaries.responder.utilities.DiaryContext;
import com.rsmaxwell.diaries.responder.utilities.ResolvedFragmentState;
import com.rsmaxwell.diaries.responder.utilities.FragmentLocking;
import com.rsmaxwell.diaries.responder.utilities.GetEntityManager;
import com.rsmaxwell.diaries.responder.utilities.MyMessageHandler;
import com.rsmaxwell.mqtt.rpc.responder.MessageHandler;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityTransaction;

public class Responder {

	private static final Logger log = LoggerFactory.getLogger(Responder.class);

	static final String clientID_publisher = "responder";
	static final String clientID_listener = "listener";
	static final int qos = 0;
	static MessageHandler messageHandler = new com.rsmaxwell.diaries.responder.utilities.ImageFragmentMessageHandler();
	static MyMessageHandler myMessageHandler = new MyMessageHandler(messageHandler);

	static {
		messageHandler.putHandler("getVersion", new GetVersion());
		messageHandler.putHandler("health", new Health());
		messageHandler.putHandler("register", new Register());
		messageHandler.putHandler("signin", new Signin());
		messageHandler.putHandler("refreshToken", new RefreshToken());
		messageHandler.putHandler("normaliseDiaries", new NormaliseDiaries());
		messageHandler.putHandler("normalisePages", new NormalisePages());
		messageHandler.putHandler("normaliseFragments", new NormaliseFragments());
		messageHandler.putHandler("updatePage", new UpdatePage());
		messageHandler.putHandler("updateDiary", new UpdateDiary());
		messageHandler.putHandler("addImageFragment", new com.rsmaxwell.diaries.responder.handlers.AddImageFragment());
		messageHandler.putHandler("addFragment", new AddFragment());
		messageHandler.putHandler("addAnnualFragment", new com.rsmaxwell.diaries.responder.handlers.AddAnnualFragment());
		messageHandler.putHandler("addMarquee", new AddMarquee());
		messageHandler.putHandler("updateMarquee", new UpdateMarquee());
		messageHandler.putHandler("updateFragment", new UpdateFragment());
		messageHandler.putHandler("lockFragment", new LockFragment());
		messageHandler.putHandler("unlockFragment", new UnlockFragment());
		messageHandler.putHandler("deleteFragment", new DeleteFragment());
		messageHandler.putHandler("deleteMarquee", new DeleteMarquee());
		messageHandler.putHandler("uploadFile", new UploadFile());
		messageHandler.putHandler("listFiles", new ListFiles());
		messageHandler.putHandler("deleteFile", new DeleteFile());
		messageHandler.putHandler("deleteImage", new DeleteImage());
		messageHandler.putHandler("quit", new Quit());
	}

	static Option createOption(String shortName, String longName, String argName, String description, boolean required) {
		return Option.builder(shortName).longOpt(longName).argName(argName).desc(description).hasArg().required(required).get();
	}

	public static void main(String[] args) throws Exception {

		Options options = new Options();
		options.addOption(createOption("c", "config", "Configuration", "Configuration", true));

		CommandLineParser commandLineParser = new DefaultParser();
		CommandLine commandLine = commandLineParser.parse(options, args);

		String filename = commandLine.getOptionValue("config");
		Config config = Config.read(filename);

		startFileServer(config);

		try {
			Responder responder = new Responder();
			responder.run(config);

		} catch (MqttException e) {
			reportMqttFailure(e, config.getMqtt().getServer(), config.getMqtt().getPort(), System.err);
			System.exit(1);

		} catch (Exception e) {
			System.err.println("Unexpected error: " + e.getMessage());
			e.printStackTrace();
			System.exit(2);
		}
	}

	/** Preserve the full exception tree, including suppressed lifecycle failures. */
	static void reportMqttFailure(MqttException e, String server, int port, PrintStream err) {
		if (e.getCause() instanceof ConnectException) {
			err.println("Unable to connect to MQTT broker at: " + server);
			err.println("Possible reasons:");
			err.println(" - Mosquitto is not running");
			err.println(" - Another instance of the Responder is already running");
			err.println(" - Port " + port + " is blocked or unavailable");
		} else {
			err.println("MQTT Exception occurred: " + e.getMessage());
		}
		// The connection-specific summary must not hide suppressed cleanup failures.
		e.printStackTrace(err);
	}

	static void startFileServer(Config config) throws Exception {
		DiariesConfig diariesConfig = config.getDiaries();
		Path root = Path.of(diariesConfig.getRoot());
		String diariesDirName = diariesConfig.getDiaries();
		String filesDirName = diariesConfig.getFiles();
		if (root == null) {
			throw new Exception("Root directory not configured.");
		}
		if (diariesDirName == null) {
			throw new Exception("Diaries directory not configured.");
		}
		if (filesDirName == null) {
			throw new Exception("Files directory not configured.");
		}
		Path diariesDir = root.resolve(diariesDirName);
		Path filesDir = root.resolve(filesDirName);

		// Ensure base directories exist (creates dirs if missing)
		Files.createDirectories(diariesDir);
		Files.createDirectories(filesDir);

		HttpServer server = HttpServer.create(new InetSocketAddress(8081), 0);

		// --- Context for diary pages ---
		String diariesContextName = "/diaries";
		server.createContext(diariesContextName, staticFileHandler(diariesContextName, diariesDir));

		// --- Context for uploaded files ---
		String filesContextName = "/files";
		server.createContext(filesContextName, staticFileHandler(filesContextName, filesDir));

		server.start();
		log.info("Static server running at:");
		log.info("  http://localhost:8081{}  ->  {}", diariesContextName, diariesDir);
		log.info("  http://localhost:8081{}  ->  {}", filesContextName, filesDir);
	}

	/**
	 * Creates a handler that serves files from {@code baseDir} under the URL {@code contextName}. Prevents path traversal and returns 404 for non-existing files.
	 */
	static HttpHandler staticFileHandler(String contextName, Path baseDir) {
		return (HttpExchange exchange) -> {
			try {
				// Only allow GET/HEAD
				String method = exchange.getRequestMethod();
				if (!"GET".equalsIgnoreCase(method) && !"HEAD".equalsIgnoreCase(method)) {
					exchange.sendResponseHeaders(405, -1); // Method Not Allowed
					return;
				}

				String fullPath = exchange.getRequestURI().getPath(); // e.g. "/uploads/foo/bar.jpg"
				if (!fullPath.startsWith(contextName)) {
					exchange.sendResponseHeaders(404, -1);
					return;
				}

				// Strip the context prefix to get a relative path under baseDir
				String rel = fullPath.substring(contextName.length()); // e.g. "/foo/bar.jpg"
                Path resolved;
                try {
                    var policy = new com.rsmaxwell.diaries.responder.utilities.ImagePathPolicy(baseDir);
                    resolved = policy.resolve(rel.replaceFirst("^/", ""));
                } catch (IllegalArgumentException | IOException rejected) {
                    exchange.sendResponseHeaders(404, -1);
                    return;
                }

				if (!Files.isRegularFile(resolved)) {
					exchange.sendResponseHeaders(404, -1);
					return;
				}

				// Content-Type (fallback to application/octet-stream)
				String mime = Files.probeContentType(resolved);
				if (mime == null) {
					mime = "application/octet-stream";
				}
				exchange.getResponseHeaders().add("Content-Type", mime);

				long length = Files.size(resolved);
				exchange.sendResponseHeaders(200, "HEAD".equalsIgnoreCase(method) ? -1 : length);

				if (!"HEAD".equalsIgnoreCase(method)) {
					try (OutputStream os = exchange.getResponseBody(); InputStream is = Files.newInputStream(resolved, StandardOpenOption.READ)) {
						is.transferTo(os);
					}
				}
			} catch (Exception e) {
				try {
					exchange.sendResponseHeaders(500, -1);
				} catch (IOException ignore) {
					/* best effort */ }
				log.error("Static handler error for {}: {}", contextName, e.toString(), e);
			} finally {
				exchange.close();
			}
		};
	}

	void run(Config config) throws Exception {

		DbConfig dbConfig = config.getDb();
		MqttConfig mqttConfig = config.getMqtt();
		String server = mqttConfig.getServer();
		User user = mqttConfig.getUser();

		log.debug("Config:");
		log.debug(String.format("    refreshPeriod:     %8s = %d Seconds", config.getRefreshPeriod(), config.getRefreshPeriodSeconds()));
		log.debug(String.format("    refreshExpiration: %8s = %d Seconds", config.getRefreshExpiration(), config.getRefreshExpirationSeconds()));
		log.debug(String.format("    normaliseOnStartup: %8s", config.getNormaliseOnStartup()));

		// @formatter:off
		try (EntityManagerFactory entityManagerFactory = GetEntityManager.adminFactory(dbConfig);
			 EntityManager entityManager = entityManagerFactory.createEntityManager()) {
			// @formatter:on

			DiaryContext context = createContext(config, entityManagerFactory, entityManager);

			// Synchronise the topic tree with the database
			Synchronise sync = new Synchronise();
			sync.perform(config, context, server, user);
			// sync.test(context, server, user);

			// Respond to user requests till asked to quit
			respond(context, server, user);

			log.info("Success");
		}
	}

	/** Startup wiring shared with integration tests; no broker or database replay side effects. */
	static DiaryContext createContext(Config config, EntityManagerFactory entityManagerFactory, EntityManager entityManager) throws Exception {
		DiaryRepository diaryRepository = new DiaryRepositoryImpl(entityManager);
		PageRepository pageRepository = new PageRepositoryImpl(entityManager);
		PersonRepository personRepository = new PersonRepositoryImpl(entityManager);
		FragmentRepository fragmentRepository = new FragmentRepositoryImpl(entityManager);
		MarqueeRepository marqueeRepository = new MarqueeRepositoryImpl(entityManager);
		ImageRepository imageRepository = new ImageRepositoryImpl(entityManager);

		DiaryContext context = new DiaryContext();
		context.setConfig(config);
		context.setEntityManagerFactory(entityManagerFactory);
		context.setEntityManager(entityManager);
		context.setDiaryRepository(diaryRepository);
		context.setPageRepository(pageRepository);
		context.setPersonRepository(personRepository);
		context.setFragmentRepository(fragmentRepository);
		context.setMarqueeRepository(marqueeRepository);
		context.setImageRepository(imageRepository);
		context.setSecret(config.getSecret());
		context.setDiaries(config.getDiaries());
		context.setRefreshPeriod(config.getRefreshPeriodSeconds());
		context.setRefreshExpiration(config.getRefreshExpirationSeconds());
		return context;
	}

	private void respond(DiaryContext context, String server, User user) throws Exception {

		MqttClientPersistence pubPersistence = new MemoryPersistence();
		MqttAsyncClient publisherClient = new ManifestPublisherClient(server, clientID_publisher, pubPersistence,
				context.getRetainedManifest());

		MqttClientPersistence subPersistence = new MemoryPersistence();
		MqttAsyncClient listenerClient = new MqttAsyncClient(server, clientID_listener, subPersistence);

		messageHandler.setContext(context);
		messageHandler.setPublisherClient(publisherClient);
		messageHandler.setListenerClient(listenerClient);
		context.setPublisherClient(publisherClient);
		listenerClient.setCallback(myMessageHandler);

		log.info(String.format("Connecting to broker '%s' as '%s'", server, clientID_publisher));
		MqttConnectionOptions publisherConnOpts = new MqttConnectionOptions();
		publisherConnOpts.setUserName(user.getUsername());
		publisherConnOpts.setPassword(user.getPassword().getBytes());
		publisherConnOpts.setCleanStart(false);
		publisherConnOpts.setAutomaticReconnect(true);

		publisherClient.connect(publisherConnOpts).waitForCompletion();

		context.setPublisherClient(publisherClient);
		releaseStaleLocks(context);

		log.info(String.format("Connecting to broker '%s' as '%s'", server, clientID_listener));
		MqttConnectionOptions listenerConnOpts = new MqttConnectionOptions();
		listenerConnOpts.setUserName(user.getUsername());
		listenerConnOpts.setPassword(user.getPassword().getBytes());
		listenerConnOpts.setCleanStart(false);
		listenerConnOpts.setAutomaticReconnect(true);

		listenerClient.connect(listenerConnOpts).waitForCompletion();

		// Wait till quit request received
		messageHandler.waitForCompletion();

		publisherClient.disconnect().waitForCompletion();
		listenerClient.disconnect().waitForCompletion();
	}

	private void releaseStaleLocks(DiaryContext context) throws Exception {

		FragmentRepository fragmentRepository = context.getFragmentRepository();

		EntityManager em = context.getEntityManager();
		EntityTransaction tx = em.getTransaction();

		Instant olderThan = Instant.now().minus(context.getConfig().getFragmentLockTtl());

		List<ResolvedFragmentState> releasedFragments = new ArrayList<>();

		try {
			tx.begin();

			Iterable<FragmentDBDTO> staleLockedFragmentDTOs = fragmentRepository.findStaleLocks(olderThan);

			for (FragmentDBDTO fragmentDTO : staleLockedFragmentDTOs) {

				Fragment fragment = context.inflateFragment(fragmentDTO);

				log.info("Responder.releaseStaleLocks: releasing stale lock on fragment id={}, lockUserId={}, lockSessionId={}, lockTimeStamp={}", fragment.getId(),
						fragment.getLock() == null ? null : fragment.getLock().lockUserId(), fragment.getLock() == null ? null : fragment.getLock().lockSessionId(),
						fragment.getLock() == null ? null : fragment.getLock().lockTimeStamp());

				ResolvedFragmentState resolvedState = FragmentLocking.clearLockInCurrentTransaction(context, fragment);

				releasedFragments.add(resolvedState);
			}

			tx.commit();

		} catch (Exception e) {
			if (tx.isActive()) {
				tx.rollback();
			}
			throw e;
		}

		/*
		 * Publish only after the DB transaction has committed. Otherwise clients could see an unlocked fragment that was not actually committed to the database.
		 */
		for (ResolvedFragmentState resolvedState : releasedFragments) {
			FragmentLocking.publish(context, resolvedState);
		}
	}
}
