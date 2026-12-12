package com.wumin.merminal.core;

import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

final class ByteQueue {

  private final byte[] mBuffer;
  private int mHead;
  private int mStoredBytes;
  private volatile boolean mOpen = true;

  private final ReentrantLock mLock = new ReentrantLock();
  private final Condition mReadCondition = mLock.newCondition();
  private final Condition mWriteCondition = mLock.newCondition();

  public ByteQueue(int size) {
    mBuffer = new byte[size];
  }

  public void close() {
    mLock.lock();
    try {
      mOpen = false;
      mReadCondition.signalAll();
      mWriteCondition.signalAll();
    } finally {
      mLock.unlock();
    }
  }

  public int read(byte[] buffer, boolean block) {
    mLock.lock();
    try {
      while (mStoredBytes == 0 && mOpen) {
        if (block) {
          try {
            mReadCondition.await();
          } catch (InterruptedException e) {
            // Ignore.
          }
        } else {
          return 0;
        }
      }
      if (!mOpen && mStoredBytes == 0) return -1;

      int totalRead = 0;
      int bufferLength = mBuffer.length;
      boolean wasFull = bufferLength == mStoredBytes;
      int length = buffer.length;
      int offset = 0;
      while (length > 0 && mStoredBytes > 0) {
        int oneRun = Math.min(bufferLength - mHead, mStoredBytes);
        int bytesToCopy = Math.min(length, oneRun);
        System.arraycopy(mBuffer, mHead, buffer, offset, bytesToCopy);
        mHead += bytesToCopy;
        if (mHead >= bufferLength) mHead = 0;
        mStoredBytes -= bytesToCopy;
        length -= bytesToCopy;
        offset += bytesToCopy;
        totalRead += bytesToCopy;
      }
      if (wasFull) mWriteCondition.signal();
      return totalRead;
    } finally {
      mLock.unlock();
    }
  }

  public boolean write(byte[] buffer, int offset, int lengthToWrite) {
    if (lengthToWrite + offset > buffer.length) {
      throw new IllegalArgumentException("length + offset > buffer.length");
    } else if (lengthToWrite <= 0) {
      throw new IllegalArgumentException("length <= 0");
    }

    final int bufferLength = mBuffer.length;

    mLock.lock();
    try {
      while (lengthToWrite > 0) {
        while (bufferLength == mStoredBytes && mOpen) {
          try {
            mWriteCondition.await();
          } catch (InterruptedException e) {
            // Ignore.
          }
        }
        if (!mOpen) return false;
        final boolean wasEmpty = mStoredBytes == 0;
        int bytesToWriteBeforeWaiting = Math.min(lengthToWrite, bufferLength - mStoredBytes);
        lengthToWrite -= bytesToWriteBeforeWaiting;

        while (bytesToWriteBeforeWaiting > 0) {
          int tail = mHead + mStoredBytes;
          int oneRun;
          if (tail >= bufferLength) {
            tail = tail - bufferLength;
            oneRun = mHead - tail;
          } else {
            oneRun = bufferLength - tail;
          }
          int bytesToCopy = Math.min(oneRun, bytesToWriteBeforeWaiting);
          System.arraycopy(buffer, offset, mBuffer, tail, bytesToCopy);
          offset += bytesToCopy;
          bytesToWriteBeforeWaiting -= bytesToCopy;
          mStoredBytes += bytesToCopy;
        }
        if (wasEmpty) mReadCondition.signal();
      }
      return true;
    } finally {
      mLock.unlock();
    }
  }
}
