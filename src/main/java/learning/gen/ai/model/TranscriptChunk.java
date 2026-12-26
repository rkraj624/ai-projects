package learning.gen.ai.model;

public class TranscriptChunk {

    private String videoId;
    private double startTime;
    private double endTime;
    private String transcript;

    public TranscriptChunk() {
    }

    public TranscriptChunk(String videoId, double startTime, double endTime, String transcript) {
        this.videoId = videoId;
        this.startTime = startTime;
        this.endTime = endTime;
        this.transcript = transcript;
    }

    public String getVideoId() {
        return videoId;
    }

    public void setVideoId(String videoId) {
        this.videoId = videoId;
    }

    public double getStartTime() {
        return startTime;
    }

    public void setStartTime(double startTime) {
        this.startTime = startTime;
    }

    public double getEndTime() {
        return endTime;
    }

    public void setEndTime(double endTime) {
        this.endTime = endTime;
    }

    public String getTranscript() {
        return transcript;
    }

    public void setTranscript(String transcript) {
        this.transcript = transcript;
    }

    @Override
    public String toString() {
        return "TranscriptChunk{" +
                "videoId='" + videoId + '\'' +
                ", startTime=" + startTime +
                ", endTime=" + endTime +
                ", transcript='" + transcript + '\'' +
                '}';
    }
}