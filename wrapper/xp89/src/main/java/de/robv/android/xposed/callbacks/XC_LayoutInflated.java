package de.robv.android.xposed.callbacks;

public abstract class XC_LayoutInflated implements Comparable<XC_LayoutInflated> {
    @SuppressWarnings("deprecation")
    public XC_LayoutInflated() {
        super();
    }
    
    public XC_LayoutInflated(int priority) {
        
    }

    public static final class LayoutInflatedParam{  }

    public abstract void handleLayoutInflated(LayoutInflatedParam liparam) throws Throwable;

    public class Unhook implements IXUnhook<XC_LayoutInflated> {

        public int getId() {
            return 0;
        }

        @Override
        public XC_LayoutInflated getCallback() {
            return XC_LayoutInflated.this;
        }

        @Override
        public void unhook() {

        }

    }
}
