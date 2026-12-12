.method airHasSubtitleCues()Z
    .locals 1
    iget-object v0, p0, Lmov/film/PlayerActivity;->cues:Ljava/util/List;
    if-eqz v0, :empty
    invoke-interface {v0}, Ljava/util/List;->isEmpty()Z
    move-result v0
    xor-int/lit8 v0, v0, 0x1
    return v0
    :empty
    const/4 v0, 0x0
    return v0
.end method

.method airSubtitleShift()I
    .locals 1
    iget v0, p0, Lmov/film/PlayerActivity;->cueShift:I
    return v0
.end method

.method airSubtitleCues()Ljava/util/List;
    .locals 1
    iget-object v0, p0, Lmov/film/PlayerActivity;->cues:Ljava/util/List;
    return-object v0
.end method

.method airSubtitlePosition()I
    .locals 1
    iget v0, p0, Lmov/film/PlayerActivity;->scrubTo:I
    if-ltz v0, :playback
    return v0
    :playback
    invoke-direct {p0}, Lmov/film/PlayerActivity;->position()I
    move-result v0
    return v0
.end method

.method airMenuChrome()[Landroid/view/View;
    .locals 3
    const/4 v0, 0x4
    new-array v0, v0, [Landroid/view/View;
    iget-object v1, p0, Lmov/film/PlayerActivity;->panel:Landroid/widget/LinearLayout;
    const/4 v2, 0x0
    aput-object v1, v0, v2
    iget-object v1, p0, Lmov/film/PlayerActivity;->transport:Landroid/widget/LinearLayout;
    const/4 v2, 0x1
    aput-object v1, v0, v2
    iget-object v1, p0, Lmov/film/PlayerActivity;->topBox:Landroid/view/View;
    const/4 v2, 0x2
    aput-object v1, v0, v2
    iget-object v1, p0, Lmov/film/PlayerActivity;->options:Landroid/widget/LinearLayout;
    const/4 v2, 0x3
    aput-object v1, v0, v2
    return-object v0
.end method

.method airSubtitlePanel()Landroid/view/View;
    .locals 1
    iget-object v0, p0, Lmov/film/PlayerActivity;->sheet:Landroid/widget/LinearLayout;
    return-object v0
.end method

.method airSubtitleSkipPrompt()Landroid/view/View;
    .locals 1
    iget-object v0, p0, Lmov/film/PlayerActivity;->skipKey:Landroid/widget/TextView;
    return-object v0
.end method

.method airSubtitlePlayerControls()[Landroid/view/View;
    .locals 1
    invoke-direct {p0}, Lmov/film/PlayerActivity;->layers()[Landroid/view/View;
    move-result-object v0
    return-object v0
.end method

.method airSubtitlePickerOpen(Z)V
    .locals 0
    iput-boolean p1, p0, Lmov/film/PlayerActivity;->airSubtitlePickerOpen:Z
    return-void
.end method

.method airSubtitlePickerMediaKey(Landroid/view/KeyEvent;)Z
    .locals 1
    iget-boolean v0, p0, Lmov/film/PlayerActivity;->airSubtitlePickerOpen:Z
    if-eqz v0, :done
    invoke-static {p0, p1}, Lmov/film/SubtitleControls;->mediaKey(Lmov/film/PlayerActivity;Landroid/view/KeyEvent;)Z
    move-result v0
    :done
    return v0
.end method

.method airSubtitlePlayWhenReady()Z
    .locals 1
    invoke-direct {p0}, Lmov/film/PlayerActivity;->casting()Z
    move-result v0
    if-eqz v0, :local
    iget-boolean v0, p0, Lmov/film/PlayerActivity;->castPlaying:Z
    return v0
    :local
    iget-object v0, p0, Lmov/film/PlayerActivity;->player:Landroidx/media3/exoplayer/ExoPlayer;
    if-eqz v0, :no_player
    invoke-interface {v0}, Landroidx/media3/common/Player;->getPlayWhenReady()Z
    move-result v0
    return v0
    :no_player
    const/4 v0, 0x0
    return v0
.end method

.method airSubtitlePlayback(Z)V
    .locals 1
    invoke-virtual {p0}, Lmov/film/PlayerActivity;->airSubtitlePlayWhenReady()Z
    move-result v0
    if-eq v0, p1, :done
    invoke-direct {p0}, Lmov/film/PlayerActivity;->casting()Z
    move-result v0
    if-eqz v0, :local
    invoke-virtual {p0}, Lmov/film/PlayerActivity;->toggle()V
    return-void
    :local
    iget-object v0, p0, Lmov/film/PlayerActivity;->player:Landroidx/media3/exoplayer/ExoPlayer;
    if-eqz v0, :done
    if-eqz p1, :pause
    invoke-interface {v0}, Landroidx/media3/common/Player;->play()V
    invoke-direct {p0}, Lmov/film/PlayerActivity;->applySpeed()V
    goto :sync
    :pause
    invoke-interface {v0}, Landroidx/media3/common/Player;->pause()V
    invoke-direct {p0}, Lmov/film/PlayerActivity;->remember()V
    :sync
    invoke-direct {p0}, Lmov/film/PlayerActivity;->sync()V
    invoke-direct {p0}, Lmov/film/PlayerActivity;->keep()V
    :done
    return-void
.end method

.method airSubtitleRow(Ljava/lang/String;Landroid/view/View$OnClickListener;)Landroid/view/View;
    .locals 1
    const/4 v0, 0x0
    invoke-direct {p0, p1, v0, p2}, Lmov/film/PlayerActivity;->row(Ljava/lang/String;ZLandroid/view/View$OnClickListener;)Landroid/view/View;
    move-result-object v0
    return-object v0
.end method

.method airAddSubtitleRow(Landroid/view/View;)V
    .locals 1
    const/4 v0, 0x0
    invoke-direct {p0, p1, v0}, Lmov/film/PlayerActivity;->add(Landroid/view/View;Z)V
    return-void
.end method

.method airShiftSubtitles(I)V
    .locals 1
    iget v0, p0, Lmov/film/PlayerActivity;->cueShift:I
    add-int/2addr v0, p1
    invoke-virtual {p0, v0}, Lmov/film/PlayerActivity;->airSetSubtitleShift(I)V
    return-void
.end method

.method airSetSubtitleShift(I)V
    .locals 1
    invoke-virtual {p0}, Lmov/film/PlayerActivity;->airHasSubtitleCues()Z
    move-result v0
    if-eqz v0, :done
    invoke-static {p0}, Lmov/film/SubtitleSync;->cancel(Lmov/film/PlayerActivity;)V
    iput p1, p0, Lmov/film/PlayerActivity;->cueShift:I
    invoke-direct {p0}, Lmov/film/PlayerActivity;->beat()V
    :done
    return-void
.end method

.method airSubtitleTurn()I
    .locals 1
    iget v0, p0, Lmov/film/PlayerActivity;->subsTurn:I
    return v0
.end method

.method airShowSubtitles(ILmov/film/SubsOnline$Found;Ljava/lang/String;Ljava/lang/String;ZLjava/util/List;Ljava/lang/String;ZZLmov/film/SubsSync$Fit;)V
    .locals 0
    invoke-direct/range {p0 .. p10}, Lmov/film/PlayerActivity;->showOnlineCues(ILmov/film/SubsOnline$Found;Ljava/lang/String;Ljava/lang/String;ZLjava/util/List;Ljava/lang/String;ZZLmov/film/SubsSync$Fit;)V
    return-void
.end method

.method airSubtitleVideo()Ljava/lang/String;
    .locals 1
    iget-object v0, p0, Lmov/film/PlayerActivity;->url:Ljava/lang/String;
    return-object v0
.end method

.method airSubtitleDuration()I
    .locals 1
    invoke-direct {p0}, Lmov/film/PlayerActivity;->duration()I
    move-result v0
    return v0
.end method

.method airSpeechSide(Ljava/lang/String;)Lmov/film/Align$Side;
    .locals 1
    invoke-direct {p0, p1}, Lmov/film/PlayerActivity;->ownSide(Ljava/lang/String;)Lmov/film/Align$Side;
    move-result-object v0
    return-object v0
.end method

.method airSpeechBlocked(Lmov/film/Align$Side;)Z
    .locals 1
    invoke-direct {p0, p1}, Lmov/film/PlayerActivity;->speechBlocked(Lmov/film/Align$Side;)Ljava/lang/String;
    move-result-object v0
    invoke-virtual {v0}, Ljava/lang/String;->isEmpty()Z
    move-result v0
    xor-int/lit8 v0, v0, 0x1
    return v0
.end method

.method airSubtitleChoice()Lmov/film/SubsOnline$Found;
    .locals 1
    iget-object v0, p0, Lmov/film/PlayerActivity;->onlineChoice:Lmov/film/SubsOnline$Found;
    return-object v0
.end method

.method airSubtitleFit()Lmov/film/SubsSync$Fit;
    .locals 1
    iget-object v0, p0, Lmov/film/PlayerActivity;->onlineFit:Lmov/film/SubsSync$Fit;
    return-object v0
.end method

.method airSpeechProgress(Ljava/lang/String;)V
    .locals 3
    invoke-virtual {p1}, Ljava/lang/String;->isEmpty()Z
    move-result v0
    xor-int/lit8 v0, v0, 0x1
    iget-object v1, p0, Lmov/film/PlayerActivity;->hunt:Landroid/widget/LinearLayout;
    if-eqz v1, :air_status
    const/4 v2, 0x0
    invoke-virtual {v1, v2}, Landroid/view/ViewGroup;->getChildAt(I)Landroid/view/View;
    move-result-object v1
    if-eqz v0, :air_spinner
    const/16 v2, 0x8
    :air_spinner
    invoke-virtual {v1, v2}, Landroid/view/View;->setVisibility(I)V
    :air_status
    invoke-direct {p0, v0, p1}, Lmov/film/PlayerActivity;->subsHunt(ZLjava/lang/String;)V
    return-void
.end method

.method airApplyFit(Ljava/util/List;Lmov/film/SubsSync$Fit;)V
    .locals 0
    iput-object p2, p0, Lmov/film/PlayerActivity;->onlineFit:Lmov/film/SubsSync$Fit;
    iput-object p1, p0, Lmov/film/PlayerActivity;->cues:Ljava/util/List;
    invoke-direct {p0}, Lmov/film/PlayerActivity;->beat()V
    return-void
.end method
