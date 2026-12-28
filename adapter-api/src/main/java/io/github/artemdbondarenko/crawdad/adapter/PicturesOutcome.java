package io.github.artemdbondarenko.crawdad.adapter;

/** What became of the pictures the service gave an adapter ({@code ADAPTER-52}). */
public enum PicturesOutcome {

    /** The agent gets them with the next text of the session. */
    TAKEN,

    /** The adapter or the model in use does not support pictures: the agent does not get them. */
    NOT_SUPPORTED
}
