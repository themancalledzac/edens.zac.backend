-- V64: a gallery password is either NULL or a non-empty string, and the database enforces it.
--
-- Java treats a password as set when it is non-null and non-empty (CollectionEntity.isPasswordSet).
-- Several SQL filters test `gallery_password IS NULL`. An empty string would count as protected in
-- SQL and as unprotected in Java. Turning empty strings into NULL and forbidding them makes the two
-- tests agree on every row. Whitespace-only passwords are non-empty, so both sides treat them as
-- protected; new ones are refused at input.
UPDATE collection
   SET gallery_password = NULL
 WHERE gallery_password = '';

ALTER TABLE collection
  ADD CONSTRAINT collection_gallery_password_not_empty
  CHECK (gallery_password IS NULL OR gallery_password <> '');
