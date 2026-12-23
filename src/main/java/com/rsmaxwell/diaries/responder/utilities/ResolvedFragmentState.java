package com.rsmaxwell.diaries.responder.utilities;

import com.rsmaxwell.diaries.responder.model.Fragment;
import com.rsmaxwell.diaries.responder.model.Marquee;
import com.rsmaxwell.diaries.responder.model.Image;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;

public class ResolvedFragmentState {
	private final Fragment fragment;
	private final Marquee marquee;

	public ResolvedFragmentState(Fragment fragment, Marquee marquee) {
		this.fragment = fragment;
		this.marquee = marquee;
	}

	public Image getImage() { return fragment.getImage(); }

	/**
	 * Writer validation; readers may expose incomplete legacy state for repair. Refusals are 400
	 * {@link RpcStatusException}s with reason codes (0088-FEAT).
	 */
	public void validateForWrite() {
		// 0093-CHG: one fragment kind; any fragment may hold an Image, a link and a Marquee.
		if (fragment.getImageId() != null && getImage() == null)
			throw RpcStatusException.badRequest(DiariesReasons.IMAGE_NOT_FOUND, fragment.getImageId());
		if (fragment.getImageLinkUrl() != null) {
			ImageLinkWritePolicy.validate(fragment.getImageLinkUrl());
			// 0093-CHG: the link is the Image's click-through; a link without an Image is never shown.
			if (fragment.getImageId() == null)
				throw RpcStatusException.badRequest(DiariesReasons.IMAGE_LINK_REQUIRES_IMAGE);
		}
		if (marquee != null && (marquee.getFragment() != fragment
				|| fragment.getPageId() == null || fragment.getPage() == null))
			throw RpcStatusException.badRequest(DiariesReasons.MARQUEE_MISMATCH);
	}

	public Fragment getFragment() {
		return fragment;
	}

	public Marquee getMarquee() {
		return marquee;
	}
}
