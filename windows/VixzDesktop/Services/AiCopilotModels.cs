using System.Collections.Generic;
using VixzDesktop.Models;

namespace VixzDesktop.Services
{
    public enum AiCommandType
    {
        PlayVideo,
        Summarize,
        ControlSeek,
        ControlPause,
        ControlPlay,
        SetSleepTimer,
        SearchFeed,
        ChatAnswer,
        VideoQna,
        GeneralAnswer
    }

    public class AiCommandResult
    {
        public AiCommandType Type { get; set; }
        public string ResponseMessage { get; set; } = "";
        public VideoItem? TargetVideo { get; set; }
        public double? SeekSeconds { get; set; }
        public int? TimerMinutes { get; set; }
        public string SearchQuery { get; set; } = "";
        public string? SpFilter { get; set; }
        public VideoSummaryResult? Summary { get; set; }
        public List<string> WebFacts { get; set; } = new List<string>();
        public List<TimestampChapter> TimestampJumps { get; set; } = new List<TimestampChapter>();
        public string? SourceCitation { get; set; }
    }

    public class VideoSummaryResult
    {
        public string VideoId { get; set; } = "";
        public string VideoTitle { get; set; } = "";
        public string ChannelTitle { get; set; } = "";
        public string Tldr { get; set; } = "";
        public List<string> KeyTakeaways { get; set; } = new List<string>();
        public List<TimestampChapter> Chapters { get; set; } = new List<TimestampChapter>();
        public bool HasTranscript { get; set; }
        public string? SourceCitation { get; set; }
        public string? AuthWarning { get; set; }
    }

    public class TimestampChapter
    {
        public double Seconds { get; set; }
        public string TimeFormatted { get; set; } = "";
        public string Title { get; set; } = "";
    }
}
