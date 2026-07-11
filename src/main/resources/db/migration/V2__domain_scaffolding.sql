CREATE TABLE workspaces
(
    id VARCHAR(13) NOT NULL,
    CONSTRAINT pk_workspaces PRIMARY KEY (id)
);

CREATE TABLE workspace_members
(
    id VARCHAR(13) NOT NULL,
    CONSTRAINT pk_workspace_members PRIMARY KEY (id)
);

CREATE TABLE notes
(
    id VARCHAR(13) NOT NULL,
    CONSTRAINT pk_notes PRIMARY KEY (id)
);

CREATE TABLE folders
(
    id VARCHAR(13) NOT NULL,
    CONSTRAINT pk_folders PRIMARY KEY (id)
);

CREATE TABLE folder_notes
(
    folder_id VARCHAR(13) NOT NULL,
    note_id   VARCHAR(13) NOT NULL,
    CONSTRAINT pk_folder_notes PRIMARY KEY (folder_id, note_id),
    CONSTRAINT fk_folder_notes_folder FOREIGN KEY (folder_id) REFERENCES folders (id),
    CONSTRAINT fk_folder_notes_note FOREIGN KEY (note_id) REFERENCES notes (id)
);

CREATE TABLE transcription_sessions
(
    id VARCHAR(13) NOT NULL,
    CONSTRAINT pk_transcription_sessions PRIMARY KEY (id)
);

CREATE TABLE transcript_segments
(
    id VARCHAR(13) NOT NULL,
    CONSTRAINT pk_transcript_segments PRIMARY KEY (id)
);
