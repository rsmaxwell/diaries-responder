package com.rsmaxwell.diaries.responder.dto;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.paho.mqttv5.client.MqttAsyncClient;
import com.rsmaxwell.diaries.responder.sync.StartupPublication;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsmaxwell.diaries.responder.model.Base;
import com.rsmaxwell.diaries.responder.model.Fragment;
import com.rsmaxwell.diaries.responder.model.FragmentType;
import com.rsmaxwell.diaries.responder.model.FragmentPlacement;
import com.rsmaxwell.diaries.responder.model.LockInfo;
import com.rsmaxwell.diaries.responder.model.Marquee;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@SuperBuilder
@NoArgsConstructor
@AllArgsConstructor
public class FragmentPublishDTO extends Base implements Jsonable {

	private static final Logger log = LoggerFactory.getLogger(FragmentPublishDTO.class);
	private static final ObjectMapper objectMapper = new ObjectMapper();

	private Integer year;
	private Integer month;
	private Integer day;
	private BigDecimal sequence;
	private String text;
	private Long pageId;
	private Long diaryId;
	private FragmentPlacement placement;
	private FragmentType type;
	/** Optional reusable Image reference, published explicitly even when null. */
	private Long imageId;
	/** Explicit null is retained so consumers clear stale navigation links. */
	private String imageLinkUrl;
	private Long marqueeId;

	/**
	 * Lock state for this fragment (may be null / empty => unlocked).
	 */
	private LockInfo lock;

	@JsonIgnore
	private final Publisher publisher = new Publisher();

	public FragmentPublishDTO(Fragment fragment, Marquee marquee) {
		this.id = fragment.getId();
		this.version = fragment.getVersion();
		this.sequence = fragment.getSequence();
		this.year = fragment.getYear();
		this.month = fragment.getMonth();
		this.day = fragment.getDay();
		this.text = fragment.getText();
		this.pageId = fragment.getPageId();
		this.diaryId = fragment.getDiaryId();
		this.placement = fragment.getPlacement();
		this.type = fragment.getType();
		this.imageId = fragment.getImageId();
		this.imageLinkUrl = fragment.getImageLinkUrl();

		// Include lock state in MQTT payloads (if present)
		this.lock = fragment.getLock();

		this.marqueeId = null;
		if (marquee != null) {
			this.marqueeId = marquee.getId();
		} else {
			this.marqueeId = null;
		}
	}

	@Override
	public String toJson() throws JsonProcessingException {
		return objectMapper.writeValueAsString(this);
	}

	@Override
	public byte[] toJsonAsBytes() throws JsonProcessingException {
		return objectMapper.writeValueAsBytes(this);
	}

	List<String> getTopics() {
		List<String> topics = new ArrayList<String>();
		topics.add(String.format("diaries/fragments/%d", id));
		if (placement == FragmentPlacement.PREAMBLE || placement == FragmentPlacement.EPILOGUE) {
            if (diaryId != null || year == null || month != null || day != null || pageId != null) {
                throw new IllegalStateException("Annual Fragment requires year-only ownership");
            }
            topics.add(String.format("diaries/years/%d/%s/%d",
                    year, placement.name().toLowerCase(java.util.Locale.ROOT), id));
        } else {
            // Legacy DTOs with null placement still use the existing DATED topic until cutover.
            topics.add(String.format("diaries/dates/%s/%s/%s/%s", year, month, day, id));
        }
		return topics;
	}

	public void publish(ConcurrentHashMap<String, String> map) throws Exception {
		for (String topic : getTopics()) {

			log.debug("Publishing Fragment {} to map topic {}", this.getId(), topic);
			log.debug("Adding fragmentId {} to databaseMap key {}, version: {}", this.getId(), topic, this.getVersion());

			publisher.publish(map, topic, toJson().getBytes());
		}
	}

	public void publish(MqttAsyncClient client) throws Exception {
		for (String topic : getTopics()) {

			log.info("Publishing Fragment {} to topic {}", this.getId(), topic);
			log.info("Publishing fragmentId: {} to topic: {}, version: {}", this.getId(), topic, this.getVersion());

			publisher.publish(client, topic, toJson().getBytes());
		}
	}

	/** Startup worker only: wait for each QoS 1 publication before submitting the next. */
	public void publishForSynchronisation(MqttAsyncClient client) throws Exception {
		for (String topic : getTopics()) {
			StartupPublication.publish(client, topic, toJson().getBytes(), true);
		}
	}

	public void remove(ConcurrentHashMap<String, String> map) throws Exception {
		for (String topic : getTopics()) {
			publisher.publish(map, topic, Publisher.emptyPayload);
		}
	}

	public void remove(MqttAsyncClient client) throws Exception {
		for (String topic : getTopics()) {
			log.info(String.format("removing topic: %s", topic));
			publisher.publish(client, topic, Publisher.emptyPayload);
		}
	}
}
