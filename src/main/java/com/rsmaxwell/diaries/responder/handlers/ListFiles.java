package com.rsmaxwell.diaries.responder.handlers;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.paho.mqttv5.common.packet.UserProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

//EXIF
import com.drew.imaging.ImageMetadataReader;
import com.drew.metadata.Metadata;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.drew.metadata.exif.ExifSubIFDDirectory;
import com.drew.metadata.mov.QuickTimeDirectory;
import com.drew.metadata.mp4.Mp4Directory;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsmaxwell.diaries.responder.config.DiariesConfig;
import com.rsmaxwell.diaries.responder.dto.ImagePublishDTO;
import com.rsmaxwell.diaries.responder.dto.ListFilesResponse;
import com.rsmaxwell.diaries.responder.model.Role;
import com.rsmaxwell.diaries.responder.utilities.Authorization;
import com.rsmaxwell.diaries.responder.utilities.DateTakenCache;
import com.rsmaxwell.diaries.responder.utilities.DiariesReasons;
import com.rsmaxwell.diaries.responder.utilities.DiaryContext;
import com.rsmaxwell.diaries.responder.utilities.ImageItem;
import com.rsmaxwell.diaries.responder.utilities.ImagePathPolicy;
import com.rsmaxwell.mqtt.rpc.common.Response;
import com.rsmaxwell.mqtt.rpc.common.Utilities;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;
import com.rsmaxwell.mqtt.rpc.responder.RequestHandler;

import io.jsonwebtoken.Claims;

//convenience DTO (or use your own class)

public class ListFiles extends RequestHandler {

	private static final Logger log = LoggerFactory.getLogger(ListFiles.class);
	private static final ObjectMapper mapper = new ObjectMapper();

	/** 0092-FEAT: dates taken, remembered across requests and read in parallel when missing. */
	private static final DateTakenCache DATES = new DateTakenCache(ListFiles::readDateTakenMillis,
			DateTakenCache.DEFAULT_THREADS, DateTakenCache.DEFAULT_MAX_ENTRIES);

	@Override
	public Response handleRequest(Object ctx, Map<String, Object> args, List<UserProperty> userProperties) throws Exception {

		log.info("ListFiles.handleRequest: args: {}", mapper.writeValueAsString(args));

		// --- Auth ---
		String accessToken = Authorization.getAccessToken(userProperties);
		DiaryContext context = (DiaryContext) ctx;
		Claims claims = Authorization.checkToken(context, "access", accessToken);
		Authorization.checkActive(claims);
		Authorization.checkRoleAtLeast(claims, Role.EDITOR);
		log.info("ListFiles.handleRequest: Authorization.check: OK!");

		// --- Config ---
		DiariesConfig diariesConfig = context.getConfig().getDiaries();
		Path root = Path.of(diariesConfig.getRoot());
		String filesDirName = diariesConfig.getFiles();
		if (root == null || filesDirName == null) {
			throw new Exception("Files directory not configured.");
		}
		final Path filesDir = root.resolve(filesDirName);
		if (filesDir == null) {
			throw new Exception("Files directory is not configured on the server.");
		}
		log.info(String.format("ListFiles.handleRequest: filesDir: '%s'", filesDir));
		Files.createDirectories(filesDir);

		// --- Inputs ---
		final String subdir = Utilities.getStringOrDefault(args, "subdir", ""); // optional

        var paths = new ImagePathPolicy(filesDir);
        Path targetDir;
        try { targetDir = paths.resolveDirectory(subdir); }
        catch (IOException | IllegalArgumentException failure) { throw RpcStatusException.badRequest(DiariesReasons.PATH_INVALID, subdir); }

		// --- ListFiles ---
		final Set<String> allowedExt = Set.of(".png", ".jpg", ".jpeg", ".gif", ".webp");
		final String filesContext = "/files";

		// Load catalogue metadata once for the request. The previous implementation
		// performed findByRelativePath() for every filesystem entry, producing an N+1
		// database pattern on top of NAS/EXIF I/O. Keep the existing case-insensitive
		// path semantics by indexing with a folded canonical path.
		final long startedNanos = System.nanoTime();
		final Map<String, ImagePublishDTO> catalogueImages = catalogueImages(context);

		// 0092-FEAT: one directory read and one attribute read per child (see ImagePathPolicy.listVerified).
		List<ImagePathPolicy.Entry> children = paths.listVerified(targetDir);

		//@formatter:off
		// Directories first (alpha)
		List<ImageItem> dirItems = children.stream()
		    .filter(e -> e.attributes().isDirectory())
		    .sorted(Comparator.comparing(e -> e.name().toLowerCase()))
		    .map(e -> ImageItem.directory(e.name(), e.attributes().lastModifiedTime().toMillis()))
		    .collect(Collectors.toList());

		// Files next (filtered by extension, sorted by mtime desc)
		List<ImagePathPolicy.Entry> fileEntries = children.stream()
		    .filter(e -> e.attributes().isRegularFile())
		    .filter(e -> {
		        String fn = e.name().toLowerCase();
		        return allowedExt.stream().anyMatch(fn::endsWith);
		    })
		    .sorted(Comparator.comparingLong((ImagePathPolicy.Entry e) -> e.attributes().lastModifiedTime().toMillis()).reversed())
		    .collect(Collectors.toList());

		DateTakenCache.Result dates = DATES.lookup(fileEntries);

		List<ImageItem> fileItems = fileEntries.stream()
		    .map(e -> {
		        String name = e.name();
		        String url = buildUrlPath(filesContext, subdir, name);
		        Long dateTaken = dates.dates().get(e.path());
		        String relativePath = paths.canonicalPath(paths.root().relativize(e.path().toAbsolutePath().normalize()).toString());
		        ImagePublishDTO image = catalogueImage(catalogueImages, relativePath);
		        return ImageItem.file(name, url, e.attributes().size(), e.attributes().lastModifiedTime().toMillis(), dateTaken, image);
		    })
		    .collect(Collectors.toList());
		//@formatter:on

		List<ImageItem> items = new ArrayList<>(dirItems.size() + fileItems.size());
		items.addAll(dirItems);
		items.addAll(fileItems);

		// --- Success payload ---
		ListFilesResponse response = new ListFilesResponse(paths.root().relativize(targetDir), items);
		long elapsedMillis = (System.nanoTime() - startedNanos) / 1_000_000L;
		log.info("ListFiles.handleRequest: returning {} item(s) for '{}' in {} ms (dates: {} cached, {} read)", items.size(), subdir,
				elapsedMillis, dates.cached(), dates.read());
		return Response.success(response);
	}

	/** Snapshot the Image catalogue once per list request to avoid per-file repository lookups. */
	protected Map<String, ImagePublishDTO> catalogueImages(DiaryContext context) {
		Map<String, ImagePublishDTO> images = new HashMap<>();
		if (context.getImageRepository() == null) return images;

		for (var imageDTO : context.getImageRepository().findAllOrderedByRelativePath()) {
			ImagePublishDTO image = new ImagePublishDTO(imageDTO);
			images.put(catalogueKey(image.getRelativePath()), image);
		}
		return images;
	}

	/** Additive catalogue match used by listFiles; uncatalogued files remain ordinary file entries. */
	protected ImagePublishDTO catalogueImage(Map<String, ImagePublishDTO> catalogueImages, String canonicalRelativePath) {
		return catalogueImages.get(catalogueKey(canonicalRelativePath));
	}

	private static String catalogueKey(String canonicalRelativePath) {
		return canonicalRelativePath.toLowerCase(Locale.ROOT);
	}

	private static Long readDateTakenMillis(Path imagePath) {
		try {
			Metadata md = ImageMetadataReader.readMetadata(imagePath.toFile());

			// Primary: EXIF SubIFD "DateTimeOriginal" (Date Taken)
			ExifSubIFDDirectory subIfd = md.getFirstDirectoryOfType(ExifSubIFDDirectory.class);
			if (subIfd != null) {
				Date d = subIfd.getDate(ExifSubIFDDirectory.TAG_DATETIME_ORIGINAL);
				if (d == null) {
					d = subIfd.getDate(ExifSubIFDDirectory.TAG_DATETIME_DIGITIZED);
				}
				if (d != null) {
					return d.getTime();
				}
			}

			// Fallback: EXIF IFD0 "DateTime" (often last edit in camera)
			ExifIFD0Directory ifd0 = md.getFirstDirectoryOfType(ExifIFD0Directory.class);
			if (ifd0 != null) {
				Date d = ifd0.getDate(ExifIFD0Directory.TAG_DATETIME);
				if (d != null) {
					return d.getTime();
				}
			}

			// Optional fallbacks for HEIC/MP4/QuickTime containers
			QuickTimeDirectory qt = md.getFirstDirectoryOfType(QuickTimeDirectory.class);
			if (qt != null) {
				Date d = qt.getDate(QuickTimeDirectory.TAG_CREATION_TIME);
				if (d != null) {
					return d.getTime();
				}
			}
			Mp4Directory mp4 = md.getFirstDirectoryOfType(Mp4Directory.class);
			if (mp4 != null) {
				Date d = mp4.getDate(Mp4Directory.TAG_CREATION_TIME);
				if (d != null) {
					return d.getTime();
				}
			}

			return null;
		} catch (Exception e) {
			// swallow and fall back to mtime upstream
			return null;
		}
	}

	/** Join URL path segments with a single slash, ignoring empty/null parts. */
	private static String buildUrlPath(String... parts) {
		String path = Stream
				.of(parts)
					.filter(Objects::nonNull)
					.flatMap(s -> Stream.of(s.replace('\\', '/').split("/+")))
					.map(String::trim)
					.filter(s -> !s.isEmpty())
					.map(ListFiles::encodePathSegment)
					.collect(Collectors.joining("/"));
		return "/" + path;
	}

	/** Encode one URL path segment (space -> %20 instead of '+'). */
	private static String encodePathSegment(String s) {
		return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
	}
}
