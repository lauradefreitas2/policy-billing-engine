package br.com.insurtech.policybilling.application.port.out;

public interface UnitOfWork {
    void run(Runnable work);
}

