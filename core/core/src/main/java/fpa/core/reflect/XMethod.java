package fpa.core.reflect;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Objects;

/**
 * 负责XMethod相关逻辑。
 */
public class XMethod {
    /**
     * 定义XMethodFilter相关能力约束。
     */
    public interface XMethodFilter {
        /**
         * 处理onMethod相关回调。
         */
        boolean onMethod(Method m);
    }
    /**
     * 处理clz相关逻辑。
     */
    public static XMethodBuilder clz(String name){
        XMethodBuilder newBuilder = new XMethodBuilder();
        newBuilder.clazz(XClass.loadEx(name));
        return newBuilder;
    }
    /**
     * 处理clz相关逻辑。
     */
    public static XMethodBuilder clz(Class<?> clz){
        XMethodBuilder newBuilder = new XMethodBuilder();
        newBuilder.clazz(clz);
        return newBuilder;
    }
    /**
     * 处理obj相关逻辑。
     */
    public static XMethodBuilder obj(Object obj){
        XMethodBuilder newBuilder = new XMethodBuilder();
        newBuilder.obj(obj);
        return newBuilder;
    }
    /**
     * 负责XMethodBuilder相关逻辑。
     */
    public static class XMethodBuilder {

        private Class<?> clz;
        private Object obj;
        private String name;
        private boolean noLoop;
        private boolean ignoreParam;
        private boolean matchMore;
        private Class<?> retType;
        private final ArrayList<Class<?>> paramTypes = new ArrayList<>();
        private XMethodFilter filter;
        /**
         * 初始化XMethodBuilder实例。
         */
        private XMethodBuilder(){ }
        /**
         * 处理invoke相关逻辑。
         */
        public <T> T invoke(Object... params) throws Exception {
            //fillParam
            if (paramTypes.size() == 0){
                for (Object param : params){
                    if (param == null){
                        paramTypes.add(null);
                    }else {
                        paramTypes.add(param.getClass());
                    }

                }
            }
            //getMethod
            Method m = get();
            //invoke
            if (Modifier.isStatic(m.getModifiers())){
                m.setAccessible(true);
                return (T) m.invoke(null,params);
            }else {
                Objects.requireNonNull(obj,"Can't invoke a virtual method in a null object.");
                m.setAccessible(true);
                return (T) m.invoke(obj,params);
            }
        }
        /**
         * 获取NoException相关信息。
         */
        public Method getNoException(){
            try {
                return get();
            } catch (NoSuchMethodException e) {
                return null;
            }
        }
        /**
         * 处理get相关逻辑。
         */
        public Method get() throws NoSuchMethodException {
            Class<?> findClz = clz;
            if (findClz == null){
                if (obj != null) findClz = obj.getClass();
            }
            Objects.requireNonNull(findClz,"find method class can't be null (name = " + name + ", ret = " + retType + ", params = " + paramTypes);

            Class<?> findClzSave = findClz;
            while (findClz != null){
                Method[] methods = findClz.getDeclaredMethods();

                MethodLoop:
                for (Method m : methods){
                    String m_name = m.getName();
                    Class<?> m_retType = m.getReturnType();
                    Class<?>[] m_paramTypes = m.getParameterTypes();
                    if (name != null && !m_name.equals(name))continue;
                    if (retType != null && !m_retType.equals(retType))continue;
                    if (!ignoreParam){
                        if (m_paramTypes.length != paramTypes.size())continue;
                        for (int i=0;i<paramTypes.size();i++){
                            if (paramTypes.get(i) == null)continue;
                            if (!m_paramTypes[i].equals(paramTypes.get(i))){
                                if (matchMore){
                                    if (!XClass.checkClass(m_paramTypes[i],paramTypes.get(i)))continue MethodLoop;
                                }else {
                                    continue MethodLoop;
                                }
                            }
                        }
                    }
                    if (filter != null){
                        if (!filter.onMethod(m))continue;
                    }
                    m.setAccessible(true);
                    return m;
                }
                if (noLoop)break;
                findClz = findClz.getSuperclass();
            }
            throw new NoSuchMethodException("No such method(name="+name+",ret="+retType+",params="+paramTypes+") found in class "+findClzSave);
        }
        /**
         * 处理name相关逻辑。
         */
        public XMethodBuilder name(String name){
            this.name = name;
            return this;
        }
        /**
         * 处理noLoop相关逻辑。
         */
        public XMethodBuilder noLoop(){
            this.noLoop = true;
            return this;
        }
        /**
         * 处理ret相关逻辑。
         */
        public XMethodBuilder ret(Class<?> retType){
            this.retType = retType;
            return this;
        }
        /**
         * 处理matchMore相关逻辑。
         */
        public XMethodBuilder matchMore(){
            this.matchMore = true;
            return this;
        }
        /**
         * 处理param相关逻辑。
         */
        public XMethodBuilder param(Class<?>... params){
            paramTypes.addAll(Arrays.asList(params));
            return this;
        }
        /**
         * 处理ignoreParam相关逻辑。
         */
        public XMethodBuilder ignoreParam(){
            this.ignoreParam = true;
            return this;
        }
        /**
         * 处理clazz相关逻辑。
         */
        private void clazz(Class<?> clz){
            this.clz = clz;
        }
        /**
         * 处理obj相关逻辑。
         */
        private void obj(Object obj){
            this.obj = obj;
        }
        /**
         * 处理filter相关逻辑。
         */
        public XMethodBuilder filter(XMethodFilter filter){
            this.filter = filter;
            return this;
        }
    }
    /**
     * 获取AllMethod相关信息。
     */
    public static Method[] getAllMethod(String clzName,String methodName){
        Class<?> clz = XClass.loadEx(clzName);
        ArrayList<Method> methods = new ArrayList<>();
        while (clz != null){
            Method[] ms = clz.getDeclaredMethods();
            for (Method m : ms){
                if (m.getName().equals(methodName)){
                    methods.add(m);
                }
            }
            clz = clz.getSuperclass();
        }
        return methods.toArray(new Method[0]);
    }
    /**
     * 处理ParamFilter相关逻辑。
     */
    public static Filter_Param ParamFilter(int count,int pos,Class<?> clz){
        return new Filter_Param(count,pos,clz);
    }
    /**
     * 负责Filter_Param相关逻辑。
     */
    private static class Filter_Param implements XMethodFilter{
        private final int count;
        private final int pos;
        private final Class<?> clz;
        /**
         * 初始化Filter_Param实例。
         */
        public Filter_Param(int count,int pos,Class<?> clz){
            this.count = count;
            this.pos = pos;
            this.clz = clz;
        }
        /**
         * 处理onMethod相关回调。
         */
        @Override
        public boolean onMethod(Method m) {
            return m.getParameterCount() == count && m.getParameterCount() > pos && m.getParameterTypes()[pos].equals(clz);
        }
    }
}
