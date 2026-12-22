# Which Ghostty renderer can a Java host use?

The JavaFX module draws libghostty-vt's rendered **cell state**, not a texture from Ghostty.
It consumes the same Java API as the headless examples. JavaFX may accelerate Canvas through
Prism; the headless pixel test uses software rendering and says nothing about GPU throughput.

## Full Ghostty embedding

Checked against Ghostty 8f8705b5, separately from this project's libghostty-vt 1.0.1 pin.

* [Surface configuration](https://github.com/ghostty-org/ghostty/blob/8f8705b5dd28b6bf67d080ee8d48705e2a3e285f/include/ghostty.h#L505-L537)
  expects an NSView on macOS or a UIView on iOS. Neither is a JavaFX node.
  The public surface interface does not accept a pre-existing VT terminal, a RenderState,
  or a caller-owned offscreen texture. Calling ghostty_surface_draw is not a pixel readback.
* [Surface initialization](https://github.com/ghostty-org/ghostty/blob/8f8705b5dd28b6bf67d080ee8d48705e2a3e285f/src/Surface.zig#L715)
  chooses a subprocess backend. [ghostty_surface_text](https://github.com/ghostty-org/ghostty/blob/8f8705b5dd28b6bf67d080ee8d48705e2a3e285f/src/apprt/embedded.zig#L2247-L2253)
  calls [textCallback](https://github.com/ghostty-org/ghostty/blob/8f8705b5dd28b6bf67d080ee8d48705e2a3e285f/src/Surface.zig#L3463-L3469),
  a paste path. It sends input **to** the process. Do not send untrusted terminal output there.
* A native macOS host could try running a command such as zmx attach inside its own
  Ghostty surface. That would be a different integration: native view ownership, focus,
  scaling and clipping, plus a subprocess instead of an existing Java stream. It would
  not solve rendering arbitrary Rex block streams in the JavaFX scene graph.

For externally supplied bytes, keep the Java host responsible for transport. Write output
into GhosttyTerminal and route terminal replies back through the transport. Keep native
surface embedding separate unless an upstream API can accept both the host's data source
and a compositable render target. This is a source review, not a native embedding benchmark.
