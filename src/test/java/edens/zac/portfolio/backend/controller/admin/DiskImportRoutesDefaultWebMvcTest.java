package edens.zac.portfolio.backend.controller.admin;

/**
 * The disk-import routes are unmapped when no profile is set. A {@code @Profile("!prod")} on the
 * controller would pass the prod case and fail this one.
 */
class DiskImportRoutesDefaultWebMvcTest extends DiskImportRoutesUnmappedWebMvcTest {}
