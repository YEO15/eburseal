package tn.supcom.eburseal.imaging;

import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import tn.supcom.eburseal.security.AuthorizationFailureMapper;

/**
 * BUSY: 503 with Retry-After (the server is protecting itself, the request was fine).
 * TIMEOUT and REFUSED: generic 400, which the intrusion detection counts as INPUT_REJECTED:
 * a file that takes the whole time limit after passing the upload checks is most likely
 * crafted to exhaust the server.
 */
@Provider
public class ImagingRejectedMapper implements ExceptionMapper<ImagingRejectedException> {

    @Override
    public Response toResponse(ImagingRejectedException exception) {
        if (exception.reason() == ImagingRejectedException.Reason.BUSY) {
            return AuthorizationFailureMapper.problem(Response.Status.SERVICE_UNAVAILABLE)
                    .header("Retry-After", BoundedImaging.RETRY_AFTER_SECONDS)
                    .build();
        }
        return AuthorizationFailureMapper.problem(Response.Status.BAD_REQUEST).build();
    }
}
