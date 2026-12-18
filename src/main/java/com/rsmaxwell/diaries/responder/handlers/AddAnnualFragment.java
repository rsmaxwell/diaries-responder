package com.rsmaxwell.diaries.responder.handlers;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.eclipse.paho.mqttv5.common.packet.UserProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.rsmaxwell.diaries.responder.dto.FragmentPublishDTO;
import com.rsmaxwell.diaries.responder.model.Fragment;
import com.rsmaxwell.diaries.responder.model.FragmentPlacement;
import com.rsmaxwell.diaries.responder.model.FragmentType;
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

/** Creates a Page-less annual TEXT/IMAGE Fragment without synthesising a Marquee. */
public class AddAnnualFragment extends RequestHandler {

    private static final Logger log = LoggerFactory.getLogger(AddAnnualFragment.class);

    @Override
    public Response handleRequest(Object ctx, Map<String, Object> args, List<UserProperty> properties) throws Exception {
        DiaryContext context = (DiaryContext) ctx;
        var claims = Authorization.checkToken(context, "access",
                Authorization.getAccessToken(properties == null ? List.of() : properties));
        Authorization.checkActive(claims);
        Authorization.checkRoleAtLeast(claims, Role.EDITOR);

        Fragment candidate;
        try {
            if (args.containsKey("pageId") || args.containsKey("marqueeId") || args.containsKey("id")
                    || args.containsKey("x") || args.containsKey("y") || args.containsKey("width")
                    || args.containsKey("height") || args.containsKey("month") || args.containsKey("day")
                    || args.containsKey("diaryId"))
                throw RpcStatusException.badRequest(DiariesReasons.ANNUAL_NO_PAGE);
            int year = decimal(args.get("year")).intValueExact();
            if (year < 1 || year > 9999) throw RpcStatusException.badRequest(DiariesReasons.YEAR_INVALID, String.valueOf(year));
            FragmentPlacement placement = FragmentPlacement.valueOf(string(args.get("placement")));
            if (placement == FragmentPlacement.DATED) throw RpcStatusException.badRequest(DiariesReasons.DATED_NEEDS_PAGE);
            FragmentType type = FragmentType.valueOf(string(args.get("type")));
            BigDecimal sequence = decimal(args.get("sequence")).setScale(4);
            if (sequence.precision() > 10) throw RpcStatusException.badRequest(DiariesReasons.SEQUENCE_INVALID);
            String text = string(args.get("text"));
            if (text.length() > 4096) throw RpcStatusException.badRequest(DiariesReasons.TEXT_TOO_LONG, "4096");
            Long imageId = args.get("imageId") == null ? null : positiveId(args.get("imageId"));
            if (type == FragmentType.TEXT && (imageId != null || args.containsKey("imageLinkUrl")))
                throw RpcStatusException.badRequest(DiariesReasons.IMAGE_NOT_ALLOWED);
            if (type == FragmentType.IMAGE && imageId == null)
                throw RpcStatusException.badRequest(DiariesReasons.IMAGE_REQUIRED);
            candidate = Fragment.builder().version(0L).type(type).placement(placement)
                    .year(year).sequence(sequence).text(text)
                    .persistedImageId(imageId).build();
        } catch (RpcStatusException refused) {
            throw refused;
        } catch (RuntimeException invalid) {
            // 0088-FEAT: for example a non-numeric year or an unknown placement; logged, never sent.
            log.info("AddAnnualFragment: invalid request: {}", invalid.toString());
            throw RpcStatusException.badRequest(DiariesReasons.FRAGMENT_DETAILS_INVALID);
        }
        ImageLinkWritePolicy.apply(args, candidate);
        FragmentCreationResult creation;
        try {
            creation = context.saveAnnualFragmentAndNormalise(candidate);
        } catch (RpcStatusException status) {
            throw status;
        } catch (IllegalArgumentException invalid) {
            log.info("AddAnnualFragment: rejected: {}", invalid.toString());
            throw RpcStatusException.badRequest(DiariesReasons.FRAGMENT_DETAILS_INVALID);
        } catch (Exception failure) {
            throw RpcStatusException.unexpected(failure);
        }
        FragmentPublishDTO dto = new FragmentPublishDTO(creation.getFragment(), null);
        try {
            FragmentSequenceNormaliser.publishCreation(context, creation);
        } catch (Exception publishFailure) {
            log.error("Annual Fragment {} was saved, but retained publication failed; do not repeat creation blindly",
                    dto.getId(), publishFailure);
            throw RpcStatusException.internalError(DiariesReasons.FRAGMENT_PUBLISH_FAILED, String.valueOf(dto.getId()));
        }
        return Response.success(dto);
    }

    private static BigDecimal decimal(Object value) {
        if (value == null || !(value instanceof String || value instanceof Number))
            throw new IllegalArgumentException("Number required");
        return new BigDecimal(value.toString());
    }
    private static long positiveId(Object value) {
        long id = decimal(value).longValueExact();
        if (id <= 0) throw RpcStatusException.badRequest(DiariesReasons.ID_INVALID, "imageId");
        return id;
    }
    private static String string(Object value) {
        if (!(value instanceof String text)) throw new IllegalArgumentException("String required");
        return text;
    }
}
