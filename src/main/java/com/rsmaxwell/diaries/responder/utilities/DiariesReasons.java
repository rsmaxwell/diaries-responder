package com.rsmaxwell.diaries.responder.utilities;

/**
 * The reasons (codes) the Diaries Responder sends (0088-FEAT; typed inserts 0090-CHG), part B of the
 * approved catalogue ({@code change-control/.../0090-CHG/CODE-CATALOGUE.md}). The library's own reasons are in
 * {@link com.rsmaxwell.mqtt.rpc.common.Reasons}; both form one flat list. The Editor maps each code
 * to fixed text and puts in the inserts in order. Each code fixes its insert types; inserts are never passwords, tokens, raw exception
 * text, SQL or server paths.
 */
public final class DiariesReasons {

	private DiariesReasons() {
	}

	// B1. Sign-in and account (no inserts)
	public static final String BAD_CREDENTIALS = "badCredentials";
	public static final String ACCOUNT_PENDING = "accountPending";
	public static final String ACCOUNT_DISABLED = "accountDisabled";
	public static final String ACCOUNT_NOT_ACTIVE = "accountNotActive";
	public static final String ACCOUNT_NOT_SET_UP = "accountNotSetUp";
	public static final String ACCOUNT_NO_ROLE = "accountNoRole";

	// B2. Session and permission (no inserts)
	public static final String SIGN_IN_REQUIRED = "signInRequired";
	public static final String SESSION_INVALID = "sessionInvalid";
	public static final String PERMISSION_DENIED = "permissionDenied";

	// B3. Registration. Inserts: field key (string) [, limit (number)]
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
	/** Inserts: id (number). */
	public static final String FRAGMENT_NOT_FOUND = "fragmentNotFound";
	/** Inserts: id (number). */
	public static final String FRAGMENT_CHANGED = "fragmentChanged";
	/** Inserts: your version (number), current version (number). */
	public static final String STALE_VERSION = "staleVersion";
	/** Inserts: date or year as text (string), fragment id (number). */
	public static final String SEQUENCE_CHANGED = "sequenceChanged";
	public static final String FRAGMENT_LOCKED = "fragmentLocked";
	public static final String FRAGMENT_LOCKED_ELSEWHERE = "fragmentLockedElsewhere";
	public static final String FRAGMENT_NOT_LOCKED = "fragmentNotLocked";
	/** Inserts: field key (string: page, diary, placement, year, marquee, type). */
	public static final String FRAGMENT_FIELD_FIXED = "fragmentFieldFixed";
	public static final String FRAGMENT_DETAILS_INVALID = "fragmentDetailsInvalid";
	/** Inserts: id (number). */
	public static final String PAGE_NOT_FOUND = "pageNotFound";
	/** Inserts: name (string). */
	public static final String ID_INVALID = "idInvalid";
	/** Inserts: maximum (number). */
	public static final String TEXT_TOO_LONG = "textTooLong";
	public static final String SEQUENCE_INVALID = "sequenceInvalid";
	/** Inserts: year (number). */
	public static final String YEAR_INVALID = "yearInvalid";
	/** Inserts: date as text, yyyy-mm-dd (string). */
	public static final String DATE_INVALID = "dateInvalid";
	public static final String ANNUAL_NO_PAGE = "annualNoPage";
	public static final String DATED_NEEDS_PAGE = "datedNeedsPage";
	public static final String ANNUAL_FRAGMENT_TYPE = "annualFragmentType";
	/** Inserts: id (number). */
	public static final String FRAGMENT_PUBLISH_FAILED = "fragmentPublishFailed";

	// B5. Images on fragments, and image links
	/** Inserts: image id (number). */
	public static final String IMAGE_NOT_FOUND = "imageNotFound";
	/** 0090-CHG: split from imageNotFound; insert 0: file name (string). */
	public static final String IMAGE_NAME_NOT_FOUND = "imageNameNotFound";
	public static final String IMAGE_REQUIRED = "imageRequired";
	public static final String IMAGE_NOT_ALLOWED = "imageNotAllowed";
	public static final String IMAGE_LINK_INVALID = "imageLinkInvalid";
	public static final String IMAGE_LINK_CONFLICT = "imageLinkConflict";
	public static final String IMAGE_LINK_CLEAR_INVALID = "imageLinkClearInvalid";

	// B6. Marquees
	public static final String MARQUEE_GEOMETRY_INVALID = "marqueeGeometryInvalid";
	/** Inserts: fragment id (number). */
	public static final String MARQUEE_EXISTS = "marqueeExists";
	public static final String MARQUEE_MISMATCH = "marqueeMismatch";
	/** Inserts: fragment id (number). */
	public static final String MARQUEE_CHANGED = "marqueeChanged";
	public static final String MARQUEE_FRAGMENT_TYPE = "marqueeFragmentType";

	// B7. Files and the image catalogue
	public static final String STORAGE_UNAVAILABLE = "storageUnavailable";
	/** Inserts: path as the user gave it (string). */
	public static final String PATH_INVALID = "pathInvalid";
	/** Inserts: path (string). */
	public static final String PATH_PROTECTED = "pathProtected";
	/** Inserts: path (string). */
	public static final String DIRECTORY_NOT_EMPTY = "directoryNotEmpty";
	/** Inserts: name (string). */
	public static final String FILE_EXISTS = "fileExists";
	/** Inserts: maximum MB (number). */
	public static final String FILE_SIZE_INVALID = "fileSizeInvalid";
	/** Inserts: type (string). */
	public static final String FILE_TYPE_UNSUPPORTED = "fileTypeUnsupported";
	public static final String UPLOAD_INVALID = "uploadInvalid";
	/** Inserts: name (string). */
	public static final String IMAGE_FILE_MISSING = "imageFileMissing";
	/** Inserts: name (string). */
	public static final String IMAGE_REFERENCED = "imageReferenced";
	/** Inserts: name (string). */
	public static final String IMAGE_DELETE_FAILED = "imageDeleteFailed";
	/** Inserts: name (string). */
	public static final String IMAGE_DELETE_UNCONFIRMED = "imageDeleteUnconfirmed";
	/** Inserts: name (string). */
	public static final String IMAGE_UPLOAD_FAILED = "imageUploadFailed";
	/** Inserts: name (string). */
	public static final String IMAGE_UPLOAD_UNCONFIRMED = "imageUploadUnconfirmed";
	/** Inserts: id (number). */
	public static final String IMAGE_PUBLISH_FAILED = "imagePublishFailed";

	// 0086-FEAT additions (change-control/.../0086-FEAT/CODE-CATALOGUE-ADDENDUM.md)

	// B1. Sign-in and account (no inserts)
	/** 401: the password was changed; this session must sign in again. */
	public static final String CREDENTIALS_CHANGED = "credentialsChanged";
	/** 400: changePassword: the current password does not match. */
	public static final String CURRENT_PASSWORD_WRONG = "currentPasswordWrong";

	// B3. Fields
	/** Inserts: field key (string). */
	public static final String FIELD_WEAK_PASSWORD = "fieldWeakPassword";
	/** Inserts: field key (string), maximum bytes (number). */
	public static final String FIELD_TOO_MANY_BYTES = "fieldTooManyBytes";

	// B8. Users
	/** 404. Inserts: user id (number). */
	public static final String USER_NOT_FOUND = "userNotFound";
	/** 403: an administrator cannot change their own status or role. No inserts. */
	public static final String CANNOT_CHANGE_OWN_ACCOUNT = "cannotChangeOwnAccount";
	/** 403: administrator accounts cannot be changed, and ADMIN cannot be granted, through updateUser. No inserts. */
	public static final String CANNOT_CHANGE_ADMIN = "cannotChangeAdmin";
}
