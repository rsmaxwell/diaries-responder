package com.rsmaxwell.diaries.responder.utilities;

/**
 * The reasons (codes) the Diaries Responder sends (0088-FEAT), part B of the approved catalogue
 * ({@code change-control/.../0088-FEAT/CODE-CATALOGUE.md}). The library's own reasons are in
 * {@link com.rsmaxwell.mqtt.rpc.common.Reasons}; both form one flat list. The Editor maps each code
 * to fixed text and inserts the values in order. Values are never passwords, tokens, raw exception
 * text, SQL or server paths.
 */
public final class DiariesReasons {

	private DiariesReasons() {
	}

	// B1. Sign-in and account (no values)
	public static final String BAD_CREDENTIALS = "badCredentials";
	public static final String ACCOUNT_PENDING = "accountPending";
	public static final String ACCOUNT_DISABLED = "accountDisabled";
	public static final String ACCOUNT_NOT_ACTIVE = "accountNotActive";
	public static final String ACCOUNT_NOT_SET_UP = "accountNotSetUp";
	public static final String ACCOUNT_NO_ROLE = "accountNoRole";

	// B2. Session and permission (no values)
	public static final String SIGN_IN_REQUIRED = "signInRequired";
	public static final String SESSION_INVALID = "sessionInvalid";
	public static final String PERMISSION_DENIED = "permissionDenied";

	// B3. Registration. Values: field key [, limit]
	public static final String FIELD_MISSING = "fieldMissing";
	public static final String FIELD_INVALID = "fieldInvalid";
	public static final String FIELD_TOO_SHORT = "fieldTooShort";
	public static final String FIELD_TOO_LONG = "fieldTooLong";
	public static final String FIELD_BAD_FORMAT = "fieldBadFormat";
	public static final String FIELD_BAD_EMAIL = "fieldBadEmail";
	public static final String FIELD_BAD_PHONE = "fieldBadPhone";
	public static final String ALREADY_REGISTERED = "alreadyRegistered";
	public static final String REGISTRATION_FAILED = "registrationFailed";

	// B4. Fragments
	/** Values: id. */
	public static final String FRAGMENT_NOT_FOUND = "fragmentNotFound";
	/** Values: id. */
	public static final String FRAGMENT_CHANGED = "fragmentChanged";
	/** Values: yours, current. */
	public static final String STALE_VERSION = "staleVersion";
	/** Values: date or year, id. */
	public static final String SEQUENCE_CHANGED = "sequenceChanged";
	public static final String FRAGMENT_LOCKED = "fragmentLocked";
	public static final String FRAGMENT_LOCKED_ELSEWHERE = "fragmentLockedElsewhere";
	public static final String FRAGMENT_NOT_LOCKED = "fragmentNotLocked";
	/** Values: field key (page, diary, placement, year, marquee, type). */
	public static final String FRAGMENT_FIELD_FIXED = "fragmentFieldFixed";
	public static final String FRAGMENT_DETAILS_INVALID = "fragmentDetailsInvalid";
	/** Values: id. */
	public static final String PAGE_NOT_FOUND = "pageNotFound";
	/** Values: name. */
	public static final String ID_INVALID = "idInvalid";
	/** Values: maximum. */
	public static final String TEXT_TOO_LONG = "textTooLong";
	public static final String SEQUENCE_INVALID = "sequenceInvalid";
	/** Values: year. */
	public static final String YEAR_INVALID = "yearInvalid";
	/** Values: year, month, day. */
	public static final String DATE_INVALID = "dateInvalid";
	public static final String ANNUAL_NO_PAGE = "annualNoPage";
	public static final String DATED_NEEDS_PAGE = "datedNeedsPage";
	public static final String ANNUAL_FRAGMENT_TYPE = "annualFragmentType";
	/** Values: id. */
	public static final String FRAGMENT_PUBLISH_FAILED = "fragmentPublishFailed";

	// B5. Images on fragments, and image links
	/** Values: id or name. */
	public static final String IMAGE_NOT_FOUND = "imageNotFound";
	public static final String IMAGE_REQUIRED = "imageRequired";
	public static final String IMAGE_NOT_ALLOWED = "imageNotAllowed";
	public static final String IMAGE_LINK_INVALID = "imageLinkInvalid";
	public static final String IMAGE_LINK_CONFLICT = "imageLinkConflict";
	public static final String IMAGE_LINK_CLEAR_INVALID = "imageLinkClearInvalid";

	// B6. Marquees
	public static final String MARQUEE_GEOMETRY_INVALID = "marqueeGeometryInvalid";
	/** Values: fragment id. */
	public static final String MARQUEE_EXISTS = "marqueeExists";
	public static final String MARQUEE_MISMATCH = "marqueeMismatch";
	/** Values: fragment id. */
	public static final String MARQUEE_CHANGED = "marqueeChanged";
	public static final String MARQUEE_FRAGMENT_TYPE = "marqueeFragmentType";

	// B7. Files and the image catalogue
	public static final String STORAGE_UNAVAILABLE = "storageUnavailable";
	/** Values: path (as the user gave it). */
	public static final String PATH_INVALID = "pathInvalid";
	/** Values: path. */
	public static final String PATH_PROTECTED = "pathProtected";
	/** Values: path. */
	public static final String DIRECTORY_NOT_EMPTY = "directoryNotEmpty";
	/** Values: name. */
	public static final String FILE_EXISTS = "fileExists";
	/** Values: maximum (MB). */
	public static final String FILE_SIZE_INVALID = "fileSizeInvalid";
	/** Values: type. */
	public static final String FILE_TYPE_UNSUPPORTED = "fileTypeUnsupported";
	public static final String UPLOAD_INVALID = "uploadInvalid";
	/** Values: name. */
	public static final String IMAGE_FILE_MISSING = "imageFileMissing";
	/** Values: name. */
	public static final String IMAGE_REFERENCED = "imageReferenced";
	/** Values: name. */
	public static final String IMAGE_DELETE_FAILED = "imageDeleteFailed";
	/** Values: name. */
	public static final String IMAGE_DELETE_UNCONFIRMED = "imageDeleteUnconfirmed";
	/** Values: name. */
	public static final String IMAGE_UPLOAD_FAILED = "imageUploadFailed";
	/** Values: name. */
	public static final String IMAGE_UPLOAD_UNCONFIRMED = "imageUploadUnconfirmed";
	/** Values: id. */
	public static final String IMAGE_PUBLISH_FAILED = "imagePublishFailed";
}
