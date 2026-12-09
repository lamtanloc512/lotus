package lotus.studio.application.picture;

import jakarta.inject.Singleton;
import java.util.Set;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.picture.PictureMessage;
import lotus.studio.domain.picture.PictureRules;

/** A picture's tab zoomed in, out, fitted or shown at its own size ({@link PictureRules}). */
@Singleton
public final class PictureHandler implements Handler<PictureMessage> {

  @Override
  public Class<PictureMessage> owns() {
    return PictureMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of();
  }

  @Override
  public Next<Studio, Message> update(Studio s, PictureMessage msg) {
    var e = s.editors();
    return Next.of(
        s.editors(
            switch (msg) {
              case PictureMessage.Zoom(var file, var step) ->
                  EditorRules.picture(e, file, p -> p.scale(PictureRules.next(p.scale(), step)));
              case PictureMessage.Scale(var file, var scale) ->
                  EditorRules.picture(e, file, p -> p.scale(scale));
              case PictureMessage.Magnify(var file, var factor, var fitted) ->
                  EditorRules.picture(
                      e,
                      file,
                      p ->
                          p.scale(
                              PictureRules.magnified(
                                  p.scale() == PictureRules.FIT ? fitted : p.scale(),
                                  factor,
                                  fitted)));
            }));
  }
}
