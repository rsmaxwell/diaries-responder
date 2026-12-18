package com.rsmaxwell.diaries.responder.utilities;

import com.rsmaxwell.mqtt.rpc.common.Status;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;

/**
 * A registration refused with a {@link RefusalReason} (0084-DEF). A subclass of
 * {@link RpcStatusException}, so callers that expect that still work; {@code Register} catches it
 * and replies with the reason as the payload.
 */
public class RegistrationRefused extends RpcStatusException {

	private static final long serialVersionUID = 1L;

	private final transient RefusalReason reason;

	public RegistrationRefused(Status status, String code, String... values) {
		super(status, code);
		this.reason = RefusalReason.of(code, values);
	}

	/**
	 * A 400 refusal. Not named {@code badRequest}: with no values, Java would pick the inherited
	 * {@code RpcStatusException.badRequest(String)} instead of this varargs method.
	 */
	public static RegistrationRefused refuse(String code, String... values) {
		return new RegistrationRefused(Status.BAD_REQUEST, code, values);
	}

	public RefusalReason getReason() {
		return reason;
	}
}
