package com.rsmaxwell.diaries.responder.handlers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.eclipse.paho.mqttv5.common.packet.UserProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.rsmaxwell.diaries.responder.dto.FragmentPublishDTO;
import com.rsmaxwell.diaries.responder.model.Fragment;
import com.rsmaxwell.diaries.responder.model.FragmentType;
import com.rsmaxwell.diaries.responder.model.FragmentPlacement;
import com.rsmaxwell.diaries.responder.model.Role;
import com.rsmaxwell.diaries.responder.utilities.Authorization;
import com.rsmaxwell.diaries.responder.utilities.DiariesReasons;
import com.rsmaxwell.diaries.responder.utilities.DiaryContext;
import com.rsmaxwell.diaries.responder.utilities.FragmentCreationResult;
import com.rsmaxwell.diaries.responder.utilities.FragmentSequenceNormaliser;
import com.rsmaxwell.diaries.responder.utilities.ImageLinkWritePolicy;
import com.rsmaxwell.mqtt.rpc.common.Response;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;
import com.rsmaxwell.mqtt.rpc.responder.RequestHandler;

/** Creates an IMAGE fragment in the existing Page/date chronology. */
public class AddImageFragment extends RequestHandler {
    private static final Logger log = LoggerFactory.getLogger(AddImageFragment.class);
    @Override
    public Response handleRequest(Object ctx, Map<String, Object> args, List<UserProperty> properties) throws Exception {
        DiaryContext context = (DiaryContext) ctx;
        try {
            var claims = Authorization.checkToken(context, "access", Authorization.getAccessToken(properties == null ? List.of() : properties));
            Authorization.checkActive(claims);
            Authorization.checkRoleAtLeast(claims, Role.EDITOR);
        } catch (RpcStatusException | io.jsonwebtoken.JwtException | IllegalArgumentException | ClassCastException failure) {
            throw RpcStatusException.unauthorized(DiariesReasons.PERMISSION_DENIED);
        }

        Fragment candidate;
        long pageId;
        try {
            pageId = positiveId(args.get("pageId"));
            int year = number(args.get("year")).intValueExact();
            int month = number(args.get("month")).intValueExact();
            int day = number(args.get("day")).intValueExact();
            LocalDate.of(year, month, day);
            // Same four-decimal, no-rounding insertion semantics as AddFragment.
            BigDecimal sequence = number(args.get("sequence")).setScale(4);
            if (sequence.precision() > 10) throw RpcStatusException.badRequest(DiariesReasons.SEQUENCE_INVALID);
            if (!(args.get("text") instanceof String text) || text.length() > 4096)
                throw RpcStatusException.badRequest(DiariesReasons.TEXT_TOO_LONG, 4096);
            Long imageId = args.get("imageId") == null ? null : positiveId(args.get("imageId"));
            // Caller type/marquee/id fields cannot override server-authoritative identity.
            candidate = Fragment.builder().version(0L).type(FragmentType.IMAGE).placement(FragmentPlacement.DATED).persistedImageId(imageId)
                    .year(year).month(month).day(day).sequence(sequence).text(text).build();
        } catch (RpcStatusException refused) {
            throw refused;
        } catch (Exception invalid) {
            throw RpcStatusException.badRequest(DiariesReasons.FRAGMENT_DETAILS_INVALID);
        }
        if (args.containsKey("clearImageLinkUrl"))
            throw RpcStatusException.badRequest(DiariesReasons.IMAGE_LINK_CLEAR_INVALID);
        ImageLinkWritePolicy.apply(args, candidate);
        try {
            candidate.setPage(context.inflatePage(pageId));
        } catch (Exception missingPage) {
            throw RpcStatusException.badRequest(DiariesReasons.PAGE_NOT_FOUND, pageId);
        }
        FragmentCreationResult creation;
        try {
            creation = context.saveImageFragmentAndNormalise(candidate);
        } catch (RpcStatusException status) {
            throw status;
        } catch (IllegalArgumentException invalidReference) {
            // 0090-CHG: inserts are never null.
            throw candidate.getImageId() == null ? RpcStatusException.badRequest(DiariesReasons.FRAGMENT_DETAILS_INVALID)
                    : RpcStatusException.badRequest(DiariesReasons.IMAGE_NOT_FOUND, candidate.getImageId());
        } catch (Exception failure) {
            log.error("Unable to save IMAGE Fragment (pageId={}, date={}-{}-{}, imageId={})",
                    pageId, candidate.getYear(), candidate.getMonth(), candidate.getDay(), candidate.getImageId(), failure);
            throw RpcStatusException.unexpected(failure);
        }
        Fragment saved = creation.getFragment();
        FragmentPublishDTO dto = new FragmentPublishDTO(saved, null);
        try {
            FragmentSequenceNormaliser.publishCreation(context, creation);
        } catch (Exception failure) {
            log.error("Fragment {} was saved, but retained publication failed; do not repeat creation blindly",
                    saved.getId(), failure);
            throw RpcStatusException.internalError(DiariesReasons.FRAGMENT_PUBLISH_FAILED, saved.getId());
        }
        return Response.success(dto);
    }

    private static BigDecimal number(Object value) {
        if (!(value instanceof Number) && !(value instanceof String))
            throw new IllegalArgumentException("Number required");
        return new BigDecimal(value.toString());
    }

    private static long positiveId(Object value) {
        long id = number(value).longValueExact();
        if (id <= 0) throw RpcStatusException.badRequest(DiariesReasons.ID_INVALID, "id");
        return id;
    }
}
