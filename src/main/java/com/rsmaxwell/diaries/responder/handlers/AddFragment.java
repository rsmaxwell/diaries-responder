package com.rsmaxwell.diaries.responder.handlers;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.eclipse.paho.mqttv5.client.MqttAsyncClient;
import org.eclipse.paho.mqttv5.common.packet.UserProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsmaxwell.diaries.responder.dto.FragmentDBDTO;
import com.rsmaxwell.diaries.responder.dto.FragmentPublishDTO;
import com.rsmaxwell.diaries.responder.dto.MarqueePublishDTO;
import com.rsmaxwell.diaries.responder.model.Fragment;
import com.rsmaxwell.diaries.responder.model.FragmentPlacement;
import com.rsmaxwell.diaries.responder.model.Marquee;
import com.rsmaxwell.diaries.responder.model.Page;
import com.rsmaxwell.diaries.responder.model.Role;
import com.rsmaxwell.diaries.responder.utilities.Authorization;
import com.rsmaxwell.diaries.responder.utilities.DiariesReasons;
import com.rsmaxwell.diaries.responder.utilities.DiaryContext;
import com.rsmaxwell.diaries.responder.utilities.FragmentCreationResult;
import com.rsmaxwell.diaries.responder.utilities.FragmentSequenceNormaliser;
import com.rsmaxwell.diaries.responder.utilities.ImageLinkWritePolicy;
import com.rsmaxwell.mqtt.rpc.common.Response;
import com.rsmaxwell.mqtt.rpc.common.Utilities;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;
import com.rsmaxwell.mqtt.rpc.responder.RequestHandler;

import io.jsonwebtoken.Claims;

public class AddFragment extends RequestHandler {

	private static final Logger log = LoggerFactory.getLogger(AddFragment.class);
	static private ObjectMapper mapper = new ObjectMapper();

	private static final double MIN_MARQUEE_SIZE = 40.0;

	@Override
	public Response handleRequest(Object ctx, Map<String, Object> args, List<UserProperty> userProperties) throws Exception {

		log.info("AddFragment.handleRequest: args: {}", mapper.writeValueAsString(args));

		String accessToken = Authorization.getAccessToken(userProperties);
		DiaryContext context = (DiaryContext) ctx;
		Claims claims = Authorization.checkToken(context, "access", accessToken);
		Authorization.checkActive(claims);
		Authorization.checkRoleAtLeast(claims, Role.EDITOR);
		log.info("AddFragment.handleRequest: Authorization.check: OK!");

		Page page;
		Fragment fragment;
		Marquee marquee;

		try {
			Long pageId = Utilities.getLong(args, "pageId");

			Integer year = Utilities.getInteger(args, "year");
			Integer month = Utilities.getInteger(args, "month");
			Integer day = Utilities.getInteger(args, "day");
			BigDecimal sequence = Utilities.getBigDecimal(args, "sequence").setScale(4);
			String text = Utilities.getString(args, "text");

			if (text != null && text.length() > 4096)
				throw RpcStatusException.badRequest(DiariesReasons.TEXT_TOO_LONG, 4096);

			// 0093-CHG: one fragment kind. The Marquee (all four of x, y, width, height),
			// the catalogue Image and the image link are each optional.
			boolean anyGeometry = args.containsKey("x") || args.containsKey("y")
					|| args.containsKey("width") || args.containsKey("height");
			boolean withMarquee = anyGeometry && (args.get("x") != null || args.get("y") != null
					|| args.get("width") != null || args.get("height") != null);
			Double x = null, y = null, width = null, height = null;
			if (withMarquee) {
				x = Utilities.getDouble(args, "x");
				y = Utilities.getDouble(args, "y");
				width = Math.max(Utilities.getDouble(args, "width"), MIN_MARQUEE_SIZE);
				height = Math.max(Utilities.getDouble(args, "height"), MIN_MARQUEE_SIZE);
			}
			Long imageId = args.get("imageId") == null ? null : Utilities.getLong(args, "imageId");
			if (imageId != null && imageId <= 0)
				throw RpcStatusException.badRequest(DiariesReasons.ID_INVALID, "imageId");
			if (args.containsKey("clearImageLinkUrl"))
				throw RpcStatusException.badRequest(DiariesReasons.IMAGE_LINK_CLEAR_INVALID);

			page = context.inflatePage(pageId);

			Long id = 0L;
			Long version = 0L;

			//@formatter:off
            FragmentDBDTO fragmentDTO = FragmentDBDTO.builder()
                    .id(id)
                    .year(year)
                    .month(month)
                    .day(day)
                    .sequence(sequence)
                    .text(text)
					.pageId(pageId)
					.imageId(imageId)
                    .placement(FragmentPlacement.DATED)
                    .version(version)
                    .build();
			//@formatter:on

			fragment = new Fragment(page, fragmentDTO);
			ImageLinkWritePolicy.apply(args, fragment);

			//@formatter:off			
			marquee = !withMarquee ? null : Marquee.builder()
					.id(id)
					.fragment(fragment)
					.x(x)
					.y(y)
					.width(width)
					.height(height)
					.version(version)
					.build();
			//@formatter:on

		} catch (RpcStatusException e) {
			throw e;
		} catch (Exception e) {
			// 0088-FEAT: a fixed reason; the cause is logged here, never sent.
			log.info("AddFragment.handleRequest: bad args: {}", mapper.writeValueAsString(args), e);
			throw RpcStatusException.badRequest(DiariesReasons.FRAGMENT_DETAILS_INVALID);
		}

		// Create the Fragment + Marquee and close the affected date chronology in one
		// transaction. A successful add must never rely on responder startup to repair
		// sequence gaps or fractional insertion numbers.
		FragmentCreationResult creation;
		try {
			creation = context.saveFragmentAndNormalise(fragment, marquee);
		} catch (RpcStatusException e) {
			throw e;
		} catch (IllegalArgumentException invalidReference) {
			// 0090-CHG: inserts are never null.
			throw fragment.getImageId() == null ? RpcStatusException.badRequest(DiariesReasons.FRAGMENT_DETAILS_INVALID)
					: RpcStatusException.badRequest(DiariesReasons.IMAGE_NOT_FOUND, fragment.getImageId());
		} catch (Exception e) {
			throw RpcStatusException.unexpected(e);
		}

		Fragment savedFragment = creation.getFragment();
		Marquee savedMarquee = creation.getMarquee();

		// Publish the final committed created Fragment and every existing Fragment
		// renumbered by the add. Then publish the new Marquee hierarchy.
		MqttAsyncClient client = context.getPublisherClient();
		FragmentSequenceNormaliser.publishCreation(context, creation);
		FragmentPublishDTO fragmentPublishDTO = new FragmentPublishDTO(savedFragment, savedMarquee);

		if (savedMarquee != null) {
			MarqueePublishDTO marqueePublishDTO = new MarqueePublishDTO(savedMarquee);
			marqueePublishDTO.publish(client, page.getDiary().getId());
		}

		return Response.success(fragmentPublishDTO);
	}
}
