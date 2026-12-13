package com.throttlelink.link;

/** Produces candidate short codes. A seam so tests can force collisions deterministically. */
public interface CodeGenerator {

    String next(int length);
}
