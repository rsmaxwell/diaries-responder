package com.rsmaxwell.diaries.responder.handlers;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.eclipse.paho.mqttv5.common.packet.UserProperty;
import com.rsmaxwell.diaries.responder.model.Role;
import com.rsmaxwell.diaries.responder.dto.Publisher;
import com.rsmaxwell.diaries.responder.utilities.Authorization;
import com.rsmaxwell.diaries.responder.utilities.DiariesReasons;
import com.rsmaxwell.diaries.responder.utilities.DiaryContext;
import com.rsmaxwell.diaries.responder.utilities.ImageCatalogueService;
import com.rsmaxwell.diaries.responder.utilities.ImageMetadataInspector;
import com.rsmaxwell.diaries.responder.utilities.ImagePathPolicy;
import com.rsmaxwell.diaries.responder.utilities.ResolvedUpload;
import com.rsmaxwell.mqtt.rpc.common.Response;
import com.rsmaxwell.mqtt.rpc.common.Utilities;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;
import com.rsmaxwell.mqtt.rpc.responder.RequestHandler;

public class UploadFile extends RequestHandler {
    private static final String PUBLIC_FILES_CONTEXT = "/files";
    private static final long MAX_BYTES = ImageMetadataInspector.DEFAULT_MAX_BYTES;

    /**
     * 0091-DEF (N2): the largest RPC request the Responder accepts (30 MiB). An upload of
     * {@link #MAX_BYTES} (20 MiB) is about 26.7 MiB after base64 and the JSON envelope, so it fits;
     * the broker's {@code max_packet_size} is 32 MiB, so a request just under this limit still reaches
     * the Responder. A larger request is refused with 413 {@code requestTooLarge}.
     */
    public static final int MAX_REQUEST_BYTES = 30 * 1024 * 1024;
    private static final Set<String> TYPES = Set.of("image/jpeg", "image/png", "image/gif", "image/webp", "application/octet-stream");

    @Override
    public Response handleRequest(Object ctx, Map<String, Object> args, List<UserProperty> properties) throws Exception {
        DiaryContext context = (DiaryContext) ctx;
        var claims = Authorization.checkToken(context, "access", Authorization.getAccessToken(properties));
        Authorization.checkActive(claims);
        Authorization.checkRoleAtLeast(claims, Role.EDITOR);

        String name = Utilities.getString(args, "name");
        String subdir = Utilities.getStringOrDefault(args, "subdir", "");
        String type = Utilities.getString(args, "contentType");
        String bytes = Utilities.getString(args, "bytes");
        Long size = Utilities.getLong(args, "size");
        boolean overwrite = Utilities.getBooleanOrDefault(args, "overwrite", false);
        String checksum = Utilities.getStringOrDefault(args, "sha256", null);
        if (checksum != null && checksum.isBlank()) checksum = null;
        if (size == null || size < 0 || size > MAX_BYTES) throw RpcStatusException.badRequest(DiariesReasons.FILE_SIZE_INVALID, MAX_BYTES / (1024 * 1024));
        if (type == null || !TYPES.contains(type.toLowerCase(Locale.ROOT))) throw RpcStatusException.badRequest(DiariesReasons.FILE_TYPE_UNSUPPORTED, type == null ? "" : type);
        // Bound the encoded input before allocating another copy. Whitespace is not valid basic base64.
        if (bytes == null || bytes.length() > 4 * ((MAX_BYTES + 2) / 3)
                || bytes.chars().anyMatch(c -> c > 127)) throw RpcStatusException.badRequest(DiariesReasons.UPLOAD_INVALID);

        var config = context.getConfig().getDiaries();
        if (config == null || config.getRoot() == null || config.getFiles() == null)
            throw RpcStatusException.internalError(DiariesReasons.STORAGE_UNAVAILABLE);
        ImagePathPolicy paths;
        try { paths = new ImagePathPolicy(Path.of(config.getRoot()).resolve(config.getFiles())); }
        catch (IOException | IllegalArgumentException failure) { throw RpcStatusException.internalError(DiariesReasons.STORAGE_UNAVAILABLE); }
        String canonical;
        try { canonical = paths.uploadPath(subdir, name); }
        catch (IllegalArgumentException failure) { throw RpcStatusException.badRequest(DiariesReasons.PATH_INVALID, subdir.isEmpty() ? name : subdir + "/" + name); }
        var catalogue = uploadCatalogue(context);
        // Check database identity before filesystem resolution can reject a case alias.
        if (catalogue.owns(canonical)) throw RpcStatusException.conflict(DiariesReasons.PATH_PROTECTED, canonical);
        var staging = new ImageCatalogueService(paths, new ImageMetadataInspector(), catalogue, uploadPublication(context));
        try { staging.verifyStorageCapabilities(); }
        catch (IOException failure) { throw RpcStatusException.internalError(DiariesReasons.STORAGE_UNAVAILABLE); }
        ResolvedUpload upload;
        try {
            var encoded = new ByteArrayInputStream(bytes.getBytes(StandardCharsets.US_ASCII));
            var decoded = Base64.getDecoder().wrap(encoded);
            upload = staging.stage(decoded, subdir, name, type, size, checksum);
            if (encoded.available() != 0) {
                staging.discard(upload);
                throw new IOException("Trailing base64 data");
            }
        } catch (IOException | IllegalArgumentException failure) {
            // Do not expose bytes, tokens or absolute filesystem paths through error/log messages.
            throw RpcStatusException.badRequest(DiariesReasons.UPLOAD_INVALID);
        }
        try {
            // Recheck ownership under the shared file lock, then preserve any overwrite backup.
            var saved = staging.complete(upload, overwrite);
            Path target = upload.target();
            int slash = upload.relativePath().lastIndexOf('/');
            String directory = slash < 0 ? "" : upload.relativePath().substring(0, slash);
            var image = saved.map(com.rsmaxwell.diaries.responder.dto.ImagePublishDTO::new).orElse(null);
            return Response.success(new com.rsmaxwell.diaries.responder.dto.UploadFileResponse(
                    name, directory, upload.inspection().size(), target.toString(),
                    PUBLIC_FILES_CONTEXT + "/" + upload.relativePath(), image == null ? null : image.getId(), image));
        } catch (java.nio.file.FileAlreadyExistsException failure) {
            throw RpcStatusException.conflict(DiariesReasons.FILE_EXISTS, canonical);
        } catch (ImageCatalogueService.PublicationFailedException failure) {
            org.slf4j.LoggerFactory.getLogger(UploadFile.class).error(
                    "Image {} committed; retained publication failed. Database replay is required; retry will conflict.",
                    failure.committedImage().getId(), failure);
            throw RpcStatusException.internalError(DiariesReasons.IMAGE_PUBLISH_FAILED,
                    failure.committedImage().getId());
        } catch (ImageCatalogueService.RecoveryRequiredException failure) {
            org.slf4j.LoggerFactory.getLogger(UploadFile.class).error(
                    "Image upload requires recovery: target={}, backup={}", failure.target(), failure.backup());
            throw RpcStatusException.internalError(DiariesReasons.IMAGE_UPLOAD_UNCONFIRMED, canonical);
        } catch (ImageCatalogueService.WriteFailedException failure) {
            throw RpcStatusException.internalError(DiariesReasons.IMAGE_UPLOAD_FAILED, canonical);
        }
    }
    protected ImageCatalogueService.Publication uploadPublication(DiaryContext context) {
        return image -> {
            var publisher = context.getPublisherClient();
            if (publisher == null) throw new IOException("Image publisher unavailable");
            Publisher.publishAndAwait(publisher, "diaries/images/" + image.getId(), image.toJsonAsBytes());
        };
    }

    protected ImageCatalogueService.Catalogue uploadCatalogue(DiaryContext context) throws RpcStatusException {
        if (context.getEntityManagerFactory() == null)
            throw RpcStatusException.internalError(DiariesReasons.STORAGE_UNAVAILABLE);
        return ImageCatalogueService.jpaCatalogue(context.getEntityManagerFactory());
    }

}
