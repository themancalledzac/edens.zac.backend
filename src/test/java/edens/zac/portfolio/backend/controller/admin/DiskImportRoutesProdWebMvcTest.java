package edens.zac.portfolio.backend.controller.admin;

import org.springframework.test.context.ActiveProfiles;

/** The disk-import routes are unmapped under {@code prod}. */
@ActiveProfiles("prod")
class DiskImportRoutesProdWebMvcTest extends DiskImportRoutesUnmappedWebMvcTest {}
