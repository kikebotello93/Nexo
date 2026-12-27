package local.adb.manager;

import java.io.IOException;

final class LiveFrame {
    static final int MAX=4*1024*1024;
    static int size(int n)throws IOException{
        if(n<0||n>MAX)throw new IOException("Fotograma demasiado grande");
        return n;
    }
    static void dimensions(int width,int height,int cap)throws IOException{
        if((cap!=720&&cap!=1080)||width<=0||height<=0||height>cap||width>cap*16/9)
            throw new IOException("Resolución de pantalla no válida");
    }
}
