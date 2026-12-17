package com.example

import com.example.data.remote.YouTubeLiveSearchService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChannelNameParsingTest {

    @Test
    fun isGenericChannelName_flagsPlaceholdersAndPreservesRealChannels() {
        assertTrue(YouTubeLiveSearchService.isGenericChannelName(""))
        assertTrue(YouTubeLiveSearchService.isGenericChannelName("   "))
        assertTrue(YouTubeLiveSearchService.isGenericChannelName("YouTube"))
        assertTrue(YouTubeLiveSearchService.isGenericChannelName("youtube"))
        assertTrue(YouTubeLiveSearchService.isGenericChannelName("YouTube Channel"))
        assertTrue(YouTubeLiveSearchService.isGenericChannelName("Recommended"))
        assertTrue(YouTubeLiveSearchService.isGenericChannelName("Search"))
        assertTrue(YouTubeLiveSearchService.isGenericChannelName("Channel"))
        assertTrue(YouTubeLiveSearchService.isGenericChannelName("General"))
        assertTrue(YouTubeLiveSearchService.isGenericChannelName("Shorts"))

        assertFalse(YouTubeLiveSearchService.isGenericChannelName("Veritasium"))
        assertFalse(YouTubeLiveSearchService.isGenericChannelName("MKBHD"))
        assertFalse(YouTubeLiveSearchService.isGenericChannelName("Daily Dose of Internet"))
        assertFalse(YouTubeLiveSearchService.isGenericChannelName("Two Minute Papers"))
        assertFalse(YouTubeLiveSearchService.isGenericChannelName("Second Thought"))
        assertFalse(YouTubeLiveSearchService.isGenericChannelName("YouTube Originals"))
    }

    @Test
    fun parseVideoRenderers_lockupViewModel_extractsRealChannelsWithTimeWordsAndAvatars() {
        val html = """
            <html><script>
            var ytInitialData = {
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "richGridRenderer": {
                          "contents": [
                            {
                              "richItemRenderer": {
                                "content": {
                                  "lockupViewModel": {
                                    "contentId": "dQw4w9WgXcQ",
                                    "contentImage": {
                                      "thumbnailViewModel": {
                                        "overlays": [{
                                          "thumbnailOverlayTimeStatusViewModel": {
                                            "text": { "content": "12:34" }
                                          }
                                        }]
                                      }
                                    },
                                    "metadata": {
                                      "lockupMetadataViewModel": {
                                        "title": { "content": "How Physics Actually Works" },
                                        "image": {
                                          "decoratedAvatarViewModel": {
                                            "rendererContext": {
                                              "accessibilityContext": {
                                                "label": "Go to channel Veritasium"
                                              }
                                            }
                                          }
                                        },
                                        "metadata": {
                                          "contentMetadataViewModel": {
                                            "metadataRows": [
                                              { "metadataParts": [{ "text": { "content": "Veritasium" } }] },
                                              { "metadataParts": [
                                                { "text": { "content": "1.2M views" } },
                                                { "text": { "content": "3 hours ago" } }
                                              ] }
                                            ]
                                          }
                                        }
                                      }
                                    }
                                  }
                                }
                              }
                            },
                            {
                              "richItemRenderer": {
                                "content": {
                                  "lockupViewModel": {
                                    "contentId": "abc123XYZ89",
                                    "metadata": {
                                      "lockupMetadataViewModel": {
                                        "title": { "content": "Amazing Clips From Around The World" },
                                        "metadata": {
                                          "contentMetadataViewModel": {
                                            "metadataRows": [
                                              { "metadataParts": [{ "text": { "content": "Daily Dose of Internet" } }] },
                                              { "metadataParts": [
                                                { "text": { "content": "450K views" } },
                                                { "text": { "content": "1 day ago" } }
                                              ] }
                                            ]
                                          }
                                        }
                                      }
                                    }
                                  }
                                }
                              }
                            },
                            {
                              "richItemRenderer": {
                                "content": {
                                  "lockupViewModel": {
                                    "contentId": "def456UVW01",
                                    "metadata": {
                                      "lockupMetadataViewModel": {
                                        "title": { "content": "New AI Breakthrough Explained" },
                                        "metadata": {
                                          "contentMetadataViewModel": {
                                            "metadataRows": [
                                              { "metadataParts": [{ "text": { "content": "Two Minute Papers" } }] },
                                              { "metadataParts": [
                                                { "text": { "content": "98K views" } },
                                                { "text": { "content": "5 hours ago" } }
                                              ] }
                                            ]
                                          }
                                        }
                                      }
                                    }
                                  }
                                }
                              }
                            }
                          ]
                        }
                      }
                    }
                  }]
                }
              }
            };
            </script></html>
        """.trimIndent()

        val parsed = YouTubeLiveSearchService.parseVideoRenderers(html, "Recommended")
        assertEquals(3, parsed.size)

        assertEquals("Veritasium", parsed[0].channelName)
        assertEquals("12:34", parsed[0].durationText)
        assertEquals("3 hours ago", parsed[0].publishedTimeText)
        assertEquals("1.2M views", parsed[0].viewCountText)

        assertEquals("Daily Dose of Internet", parsed[1].channelName)
        assertEquals("1 day ago", parsed[1].publishedTimeText)
        assertEquals("450K views", parsed[1].viewCountText)

        assertEquals("Two Minute Papers", parsed[2].channelName)
        assertEquals("5 hours ago", parsed[2].publishedTimeText)
        assertEquals("98K views", parsed[2].viewCountText)
    }

    @Test
    fun parseVideoRenderers_nestedVideoRenderer_bothInitialDataAndFallback_extractRealChannels() {
        val videoRendererSnippet = """
            "videoRenderer": {
              "videoId": "xyz987LMN12",
              "thumbnail": { "thumbnails": [{ "url": "https://i.ytimg.com/vi/xyz987LMN12/hqdefault.jpg" }] },
              "title": {
                "runs": [{ "text": "Building A Custom Operating System" }],
                "accessibility": {
                  "accessibilityData": {
                    "label": "Building A Custom Operating System by Fireship 500,000 views 2 days ago"
                  }
                }
              },
              "longBylineText": {
                "runs": [{ "text": "Fireship" }]
              },
              "publishedTimeText": { "simpleText": "2 days ago" },
              "lengthText": { "simpleText": "8:15" },
              "shortViewCountText": { "simpleText": "500K views" }
            }
        """.trimIndent()

        val withInitialData = "<html><script>var ytInitialData = {\"results\": {$videoRendererSnippet}};</script></html>"
        val parsedInitial = YouTubeLiveSearchService.parseVideoRenderers(withInitialData, "YouTube")
        assertEquals(1, parsedInitial.size)
        assertEquals("Fireship", parsedInitial[0].channelName)
        assertEquals("8:15", parsedInitial[0].durationText)

        // Fallback path without ytInitialData wrapper (previously truncated before longBylineText!)
        val withoutInitialData = """
            {"itemSectionRenderer": {"contents": [
              {$videoRendererSnippet},
              {
                "videoRenderer": {
                  "videoId": "pqr321STU45",
                  "title": {
                    "simpleText": "Why Cities Are Changing",
                    "accessibility": {
                      "accessibilityData": {
                        "label": "Why Cities Are Changing by Second Thought 120,000 views 6 hours ago"
                      }
                    }
                  },
                  "publishedTimeText": { "simpleText": "6 hours ago" },
                  "lengthText": { "simpleText": "14:20" },
                  "shortViewCountText": { "simpleText": "120K views" }
                }
              }
            ]}}
        """.trimIndent()

        val parsedFallback = YouTubeLiveSearchService.parseVideoRenderers(withoutInitialData, "YouTube")
        assertEquals(2, parsedFallback.size)
        assertEquals("Fireship", parsedFallback[0].channelName)
        assertEquals("Second Thought", parsedFallback[1].channelName)
    }
}
