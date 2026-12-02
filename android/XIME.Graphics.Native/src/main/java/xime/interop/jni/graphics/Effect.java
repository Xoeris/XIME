package xime.interop.jni.graphics;

/** An object made from a device; closing the device closes it first. */
abstract class Effect extends NativeObject {
    private final XimeDevice device;

    Effect(XimeDevice device, long handle) {
        super(handle);
        this.device = device;
        device.effects.add(this);
    }

    @Override
    public void close() {
        super.close();
        device.effects.remove(this);
    }
}
