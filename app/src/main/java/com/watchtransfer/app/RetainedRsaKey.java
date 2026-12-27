package com.watchtransfer.app;

import java.math.BigInteger;
import java.security.interfaces.RSAPrivateCrtKey;

/**
 * libadb 3.1.1 tries to destroy the borrowed key during stream/connection cleanup,
 * while its process-wide SSLContext retains that key. Own its lifecycle in the app
 * instead. Forget pairing deletes the persisted identity and exits the process.
 */
final class RetainedRsaKey implements RSAPrivateCrtKey {
    private final RSAPrivateCrtKey delegate;
    RetainedRsaKey(RSAPrivateCrtKey delegate) { this.delegate=delegate; }
    @Override public BigInteger getModulus(){return delegate.getModulus();}
    @Override public BigInteger getPublicExponent(){return delegate.getPublicExponent();}
    @Override public BigInteger getPrivateExponent(){return delegate.getPrivateExponent();}
    @Override public BigInteger getPrimeP(){return delegate.getPrimeP();}
    @Override public BigInteger getPrimeQ(){return delegate.getPrimeQ();}
    @Override public BigInteger getPrimeExponentP(){return delegate.getPrimeExponentP();}
    @Override public BigInteger getPrimeExponentQ(){return delegate.getPrimeExponentQ();}
    @Override public BigInteger getCrtCoefficient(){return delegate.getCrtCoefficient();}
    @Override public String getAlgorithm(){return delegate.getAlgorithm();}
    @Override public String getFormat(){return delegate.getFormat();}
    @Override public byte[] getEncoded(){return delegate.getEncoded();}
    @Override public void destroy(){/* Borrowed identity; owner is the app process. */}
    @Override public boolean isDestroyed(){return false;}
}
