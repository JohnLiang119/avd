package com.mattpocock.avd;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

public class DownloadFormatTest {

    @Test
    public void prefersAacStereoThenAnyAacThenAnything() {
        assertArrayEquals(new String[]{
                "bestvideo[ext=mp4][vcodec^=avc1]+bestaudio[ext=m4a][acodec^=mp4a][audio_channels<=2]",
                "bestvideo[ext=mp4]+bestaudio[ext=m4a][acodec^=mp4a][audio_channels<=2]",
                "bestvideo[ext=mp4][vcodec^=avc1]+bestaudio[ext=m4a][acodec^=mp4a]",
                "bestvideo[ext=mp4]+bestaudio[ext=m4a][acodec^=mp4a]",
                "bestvideo[ext=mp4][vcodec^=avc1]+bestaudio[ext=m4a]",
                "bestvideo[ext=mp4]+bestaudio[ext=m4a]",
                "best[ext=mp4]",
                "best",
        }, DownloadFormat.VIDEO.split("/"));
    }

    @Test
    public void hasNoWhitespace() {
        assertFalse(DownloadFormat.VIDEO.matches(".*\\s.*"));
    }
}
