package tn.supcom.eburseal.imaging;

/** A piece of image work (rasterization, sealing, extraction). May be interrupted. */
@FunctionalInterface
public interface ImagingTask<T> {

    T call() throws Exception;
}
