package com.rsmaxwell.diaries.responder.handlers;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.eclipse.paho.mqttv5.common.packet.UserProperty;

import com.rsmaxwell.diaries.responder.dto.FragmentPublishDTO;
import com.rsmaxwell.diaries.responder.model.Fragment;
import com.rsmaxwell.diaries.responder.model.FragmentPlacement;
import com.rsmaxwell.diaries.responder.model.FragmentType;
import com.rsmaxwell.diaries.responder.model.Role;
import com.rsmaxwell.diaries.responder.utilities.Authorization;
import com.rsmaxwell.diaries.responder.utilities.DiaryContext;
import com.rsmaxwell.diaries.responder.utilities.FragmentCreationResult;
import com.rsmaxwell.diaries.responder.utilities.FragmentSequenceNormaliser;
import com.rsmaxwell.diaries.responder.utilities.ImageLinkWritePolicy;
import com.rsmaxwell.mqtt.rpc.common.Response;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;
import com.rsmaxwell.mqtt.rpc.responder.RequestHandler;

/** Creates a Page-less annual TEXT/IMAGE Fragment without synthesising a Marquee. */
public class AddAnnualFragment extends RequestHandler {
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
                    || args.containsKey("height") || args.containsKey("month") || args.containsKey("day"))
                throw new IllegalArgumentException("Annual content cannot specify a Page, Marquee, date or existing ID");
            long diaryId = positiveId(args.get("diaryId"));
            int year = decimal(args.get("year")).intValueExact();
            if (year < 1 || year > 9999) throw new IllegalArgumentException("Invalid year");
            FragmentPlacement placement = FragmentPlacement.valueOf(string(args.get("placement")));
            if (placement == FragmentPlacement.DATED) throw new IllegalArgumentException("DATED requires a Page");
            FragmentType type = FragmentType.valueOf(string(args.get("type")));
            BigDecimal sequence = decimal(args.get("sequence")).setScale(4);
            if (sequence.precision() > 10) throw new IllegalArgumentException("Invalid sequence precision");
            String text = string(args.get("text"));
            if (text.length() > 4096) throw new IllegalArgumentException("Text too long");
            Long imageId = args.get("imageId") == null ? null : positiveId(args.get("imageId"));
            if (type == FragmentType.TEXT && (imageId != null || args.containsKey("imageLinkUrl")))
                throw new IllegalArgumentException("TEXT cannot have an Image or image link");
            if (type == FragmentType.IMAGE && imageId == null)
                throw new IllegalArgumentException("IMAGE requires a Catalogue Image");
            candidate = Fragment.builder().version(0L).type(type).placement(placement)
                    .year(year).month(1).day(1).sequence(sequence).text(text)
                    .persistedDiaryId(diaryId).persistedImageId(imageId).build();
        } catch (RuntimeException invalid) {
            throw RpcStatusException.badRequest("Invalid annual Fragment request: " + invalid.getMessage());
        }
        try {
            candidate.setDiary(context.inflateDiary(candidate.getDiaryId()));
        } catch (Exception unresolved) {
            throw RpcStatusException.badRequest("Diary could not be resolved");
        }
        ImageLinkWritePolicy.apply(args, candidate);
        FragmentCreationResult creation;
        try {
            creation = context.saveAnnualFragmentAndNormalise(candidate);
        } catch (IllegalArgumentException invalid) {
            throw RpcStatusException.badRequest(invalid.getMessage());
        } catch (RpcStatusException status) {
            throw status;
        } catch (Exception failure) {
            throw RpcStatusException.internalError("Unable to save annual Fragment");
        }
        FragmentPublishDTO dto = new FragmentPublishDTO(creation.getFragment(), null);
        try {
            FragmentSequenceNormaliser.publishCreation(context, creation);
        } catch (Exception publishFailure) {
            throw RpcStatusException.internalError("Annual Fragment " + dto.getId()
                    + " was saved, but retained publication failed; do not repeat creation blindly");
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
        if (id <= 0) throw new IllegalArgumentException("Positive ID required");
        return id;
    }
    private static String string(Object value) {
        if (!(value instanceof String text)) throw new IllegalArgumentException("String required");
        return text;
    }
}
